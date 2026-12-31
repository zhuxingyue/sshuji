package com.company.sdp.module.governance.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.FieldMapping;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m1demand.mapper.FieldMappingMapper;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.company.sdp.module.result.application.ResultTableService;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 迭代二（M2）：元数据资产与字段级血缘。
 * 同步入口把 需求 / 数据源 / 结果表 / 源字段 / 结果字段 登记为 metadata_asset，
 * 并按 字段映射 生成 data_lineage（DEMAND/TABLE/FIELD 三类边），支撑元数据检索、血缘图谱与影响分析。
 */
@Slf4j
@Service
public class GovernanceService {

    private static final String KIND_DEMAND = "demand";
    private static final String KIND_SOURCE = "source";
    private static final String KIND_TABLE = "result_table";

    /** 批量写入的每批行数（单条 SQL 多值插入，控制占位符数量）。 */
    private static final int BATCH_SIZE = 200;

    /** 影响分析最大深度与边数上限：超限时返回 truncated=true，避免静默截断。 */
    private static final int MAX_IMPACT_DEPTH = 6;
    private static final int MAX_IMPACT_EDGES = 5000;

    private final DemandMapper demandMapper;
    private final SourceMapper sourceMapper;
    private final FieldMappingMapper fieldMappingMapper;
    private final DemandAppService demandAppService;
    private final ResultTableService resultTableService;
    private final JobMapper jobMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbc;

    public GovernanceService(DemandMapper demandMapper, SourceMapper sourceMapper,
                             FieldMappingMapper fieldMappingMapper, DemandAppService demandAppService,
                             ResultTableService resultTableService, JobMapper jobMapper,
                             AuditService auditService, ObjectMapper objectMapper,
                             @Qualifier("bizJdbcTemplate") JdbcTemplate jdbc) {
        this.demandMapper = demandMapper;
        this.sourceMapper = sourceMapper;
        this.fieldMappingMapper = fieldMappingMapper;
        this.demandAppService = demandAppService;
        this.resultTableService = resultTableService;
        this.jobMapper = jobMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
    }

    /** 同步元数据与血缘：demandId 为空时同步全部需求。 */
    public Map<String, Object> sync(String demandId) {
        List<CollectDemand> demands;
        if (StringUtils.hasText(demandId)) {
            CollectDemand d = demandMapper.selectById(demandId);
            if (d == null) {
                throw BizException.notFound("需求不存在：" + demandId);
            }
            demands = List.of(d);
        } else {
            demands = demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                    .orderByDesc(CollectDemand::getUpdateTime));
        }
        int assetCount = 0;
        int lineageCount = 0;
        int removedCount = 0;
        for (CollectDemand demand : demands) {
            int[] r = syncOne(demand);
            assetCount += r[0];
            lineageCount += r[1];
            removedCount += r[2];
        }
        if (!StringUtils.hasText(demandId)) {
            // 全量同步后额外清理：需求已删除的资产与无任何引用的源字段/数据源资产
            removedCount += removeGlobalOrphanAssets();
        }
        auditService.record("governance", "lineage_sync", StringUtils.hasText(demandId) ? demandId : "ALL",
                "同步元数据 " + demands.size() + " 个需求，资产 " + assetCount + " 个，血缘 " + lineageCount
                        + " 条，清理孤儿资产 " + removedCount + " 个");
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demands", demands.size());
        vo.put("assets", assetCount);
        vo.put("lineages", lineageCount);
        vo.put("removedAssets", removedCount);
        return vo;
    }

    private int[] syncOne(CollectDemand demand) {
        String demandId = demand.getDemandId();
        int assets = 0;
        List<Object[]> assetRows = new ArrayList<>();
        List<Object[]> lineageRows = new ArrayList<>();
        String demandAsset = "D_" + demandId;
        assetRows.add(assetRow(demandAsset, "需求", demand.getDemandName(),
                StringUtils.hasText(demand.getRemark()) ? demand.getRemark() : "采集需求",
                demand.getOwnerId(), "内部", json(Map.of("kind", KIND_DEMAND, "demandId", demandId,
                        "status", demand.getStatus() == null ? "" : demand.getStatus()))));
        assets++;

        DataSourceEntity source = StringUtils.hasText(demand.getSourceId())
                ? sourceMapper.selectById(demand.getSourceId()) : null;
        String sourceAsset = source == null ? null : "S_" + source.getSourceId();
        if (source != null) {
            assetRows.add(assetRow(sourceAsset, "数据源", source.getSourceName(),
                    StringUtils.hasText(source.getAuthBasis()) ? source.getAuthBasis() : "数据源",
                    source.getOwnerId(), "内部", json(Map.of("kind", KIND_SOURCE,
                            "sourceId", source.getSourceId(),
                            "sourceType", source.getSourceType() == null ? "" : source.getSourceType()))));
            assets++;
        }

        List<ResultTableMeta> metas = resultTableService.listByDemand(demandId);
        Map<String, ResultTableMeta> metaByKey = new LinkedHashMap<>();
        Map<String, List<ResultTableService.ColumnDef>> columnsByKey = new LinkedHashMap<>();
        for (ResultTableMeta m : metas) {
            String normalizedKey = ResultTableService.normalizeTableKey(m.getTableKey());
            metaByKey.put(normalizedKey, m);
            // 列映射 JSON 只解析一次，避免逐条字段映射重复反序列化
            columnsByKey.put(normalizedKey, resultTableService.columnsOfMeta(m));
        }
        List<FieldMapping> mappings = loadMappings(demandId);
        Set<String> tableKeys = new LinkedHashSet<>(metaByKey.keySet());
        for (FieldMapping m : mappings) {
            tableKeys.add(ResultTableService.normalizeTableKey(m.getTableKey()));
        }
        if (tableKeys.isEmpty()) {
            tableKeys.add("");
        }
        Map<String, String> tableAssetByKey = new LinkedHashMap<>();
        for (String key : tableKeys) {
            String tableName = ResultTableService.tableNameOf(demandId, key);
            String tableAsset = "T_" + md5Short(demandId + "::" + key);
            tableAssetByKey.put(key, tableAsset);
            ResultTableMeta meta = metaByKey.get(key);
            String displayName = meta != null && StringUtils.hasText(meta.getDisplayName())
                    ? meta.getDisplayName()
                    : ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key);
            Map<String, Object> tech = new LinkedHashMap<>();
            tech.put("kind", KIND_TABLE);
            tech.put("demandId", demandId);
            tech.put("tableKey", key);
            tech.put("tableName", tableName);
            tech.put("rowCount", meta == null || meta.getRowCount() == null ? 0 : meta.getRowCount());
            tech.put("columnCount", columnsByKey.getOrDefault(key, List.of()).size());
            assetRows.add(assetRow(tableAsset, "结果表", displayName, tableName, demand.getOwnerId(),
                    "内部", json(tech)));
            assets++;
        }

        // 先清理该需求历史血缘，再按当前映射重建
        jdbc.update("DELETE FROM data_lineage WHERE demand_id=?", demandId);

        for (Map.Entry<String, String> entry : tableAssetByKey.entrySet()) {
            String key = entry.getKey();
            String tableAsset = entry.getValue();
            lineageRows.add(lineageRow("DEMAND", demandAsset, null, tableAsset, null,
                    StringUtils.hasText(key) ? key : "默认结果表", demandId, null, null, null,
                    "DEMAND|" + demandId + "|" + key));
            if (sourceAsset != null) {
                lineageRows.add(lineageRow("TABLE", sourceAsset, null, tableAsset, null,
                        StringUtils.hasText(key) ? key : "默认结果表", demandId, null, null, null,
                        "TABLE|" + demand.getSourceId() + "|" + demandId + "|" + key));
            }
        }

        for (FieldMapping m : mappings) {
            String key = ResultTableService.normalizeTableKey(m.getTableKey());
            String tableName = ResultTableService.tableNameOf(demandId, key);
            String tableAsset = tableAssetByKey.getOrDefault(key, "T_" + md5Short(demandId + "::" + key));
            String resultField = m.getResultField();
            if (!StringUtils.hasText(resultField)) {
                continue;
            }
            // 字段资产与血缘以物理列为准（结果数据的真实字段）；业务含义作为描述
            String column = columnOf(columnsByKey.get(key), resultField, m.getSourceField());
            String resultFieldAsset = "FR_" + md5Short(tableName + "." + column);
            Map<String, Object> rfTech = new LinkedHashMap<>();
            rfTech.put("kind", "result_field");
            rfTech.put("demandId", demandId);
            rfTech.put("tableKey", key);
            rfTech.put("tableName", tableName);
            rfTech.put("fieldName", column);
            rfTech.put("column", column);
            rfTech.put("resultField", resultField);
            rfTech.put("sourceField", m.getSourceField());
            rfTech.put("bizMeaning", m.getBizMeaning());
            rfTech.put("dataType", m.getDataType());
            rfTech.put("transformRule", m.getTransformRule());
            rfTech.put("validateRule", m.getValidateRule());
            rfTech.put("parentAsset", tableAsset);
            assetRows.add(assetRow(resultFieldAsset, "字段", column,
                    StringUtils.hasText(m.getBizMeaning()) ? m.getBizMeaning() : tableName + "." + column,
                    demand.getOwnerId(), "内部", json(rfTech)));
            assets++;

            String sourceField = m.getSourceField();
            String sourceFieldAsset = null;
            if (StringUtils.hasText(sourceField)) {
                String base = sourceAsset != null ? sourceAsset : ("S_" + demand.getSourceId());
                sourceFieldAsset = "FS_" + md5Short(base + "." + sourceField);
                Map<String, Object> sfTech = new LinkedHashMap<>();
                sfTech.put("kind", "source_field");
                sfTech.put("demandId", demandId);
                sfTech.put("sourceId", demand.getSourceId());
                sfTech.put("fieldName", sourceField);
                sfTech.put("parentAsset", base);
                assetRows.add(assetRow(sourceFieldAsset, "字段", sourceField, base + "." + sourceField,
                        source == null ? demand.getOwnerId() : source.getOwnerId(), "内部", json(sfTech)));
                assets++;

                Map<String, Object> edgeDetail = new LinkedHashMap<>();
                edgeDetail.put("kind", "field_mapping");
                edgeDetail.put("sourceFieldAsset", sourceFieldAsset);
                edgeDetail.put("resultFieldAsset", resultFieldAsset);
                edgeDetail.put("dataType", m.getDataType());
                edgeDetail.put("transformRule", m.getTransformRule());
                edgeDetail.put("validateRule", m.getValidateRule());
                lineageRows.add(lineageRow("FIELD", sourceAsset != null ? sourceAsset : demand.getSourceId(),
                        sourceField, tableAsset, column, column, demandId, null, null,
                        m.getMappingId(),
                        "FIELD|" + demandId + "|" + key + "|" + column + "|" + sourceField));
            }
        }
        flushAssets(assetRows);
        int lineages = flushLineages(lineageRows);
        List<String> keepIds = new ArrayList<>(assetRows.size());
        for (Object[] row : assetRows) {
            keepIds.add(String.valueOf(row[0]));
        }
        int removed = removeDemandOrphanAssets(demandId, keepIds);
        return new int[]{assets, lineages, removed};
    }

    /**
     * 结果字段的物理列名：优先取已建表列映射；未建表时按源字段推导（非法则回退目标字段）。
     */
    private String columnOf(List<ResultTableService.ColumnDef> columns, String resultField, String sourceField) {
        if (columns != null) {
            for (ResultTableService.ColumnDef c : columns) {
                if (resultField.equals(c.resultField())) {
                    return c.column();
                }
            }
        }
        if (StringUtils.hasText(sourceField)) {
            String s = sourceField.trim();
            if (s.matches("[A-Za-z_][A-Za-z0-9_]{0,40}")) {
                return s.toLowerCase(Locale.ROOT);
            }
        }
        return resultField;
    }

    private List<FieldMapping> loadMappings(String demandId) {
        try {
            return demandAppService.mappings(demandId);
        } catch (Exception e) {
            log.warn("加载字段映射失败 demandId={}: {}", demandId, e.getMessage());
            return fieldMappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                    .eq(FieldMapping::getDemandId, demandId));
        }
    }

    private Object[] assetRow(String assetId, String assetType, String assetName, String bizDesc,
                              String ownerId, String securityLevel, String technicalMeta) {
        return new Object[]{assetId, assetType, truncate(assetName, 128), truncate(bizDesc, 255), ownerId,
                securityLevel, technicalMeta};
    }

    private Object[] lineageRow(String lineType, String srcAsset, String srcField, String dstAsset, String dstField,
                                String fieldName, String demandId, String jobId, String batchNo,
                                String transformRef, String seed) {
        return new Object[]{"L" + md5Short(seed), lineType, srcAsset, srcField, dstAsset, dstField, fieldName,
                demandId, jobId, batchNo, transformRef};
    }

    /** 批量 upsert 元数据资产：单条 SQL 多值插入，每批 BATCH_SIZE 行，避免逐条往返。 */
    private void flushAssets(List<Object[]> rows) {
        for (int i = 0; i < rows.size(); i += BATCH_SIZE) {
            List<Object[]> batch = rows.subList(i, Math.min(i + BATCH_SIZE, rows.size()));
            StringBuilder sql = new StringBuilder("INSERT INTO metadata_asset(asset_id, asset_type, asset_name, "
                    + "biz_desc, owner_id, security_level, technical_meta, create_time, update_time) VALUES ");
            List<Object> args = new ArrayList<>(batch.size() * 7);
            for (int j = 0; j < batch.size(); j++) {
                sql.append(j == 0 ? "" : ",").append("(?,?,?,?,?,?,?,NOW(3),NOW(3))");
                args.addAll(Arrays.asList(batch.get(j)));
            }
            sql.append(" ON DUPLICATE KEY UPDATE asset_type=VALUES(asset_type), asset_name=VALUES(asset_name), "
                    + "biz_desc=VALUES(biz_desc), owner_id=VALUES(owner_id), security_level=VALUES(security_level), "
                    + "technical_meta=VALUES(technical_meta), update_time=NOW(3)");
            jdbc.update(sql.toString(), args.toArray());
        }
    }

    /**
     * 批量写入血缘边：单条 SQL 多值插入，每批 BATCH_SIZE 行。
     * 同批内 lineage_id 重复（同一需求下同列同源字段的多条映射）时保留最后一条并告警，避免整批插入失败。
     */
    private int flushLineages(List<Object[]> rows) {
        Map<String, Object[]> byId = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String id = String.valueOf(row[0]);
            if (byId.put(id, row) != null) {
                log.warn("血缘边重复（同一需求下同列同源字段存在多条映射），仅保留最后一条：lineageId={}", id);
            }
        }
        List<Object[]> unique = new ArrayList<>(byId.values());
        for (int i = 0; i < unique.size(); i += BATCH_SIZE) {
            List<Object[]> batch = unique.subList(i, Math.min(i + BATCH_SIZE, unique.size()));
            StringBuilder sql = new StringBuilder("INSERT INTO data_lineage(lineage_id, line_type, src_asset, "
                    + "src_field, dst_asset, dst_field, field_name, demand_id, job_id, batch_no, transform_ref) "
                    + "VALUES ");
            List<Object> args = new ArrayList<>(batch.size() * 11);
            for (int j = 0; j < batch.size(); j++) {
                sql.append(j == 0 ? "" : ",").append("(?,?,?,?,?,?,?,?,?,?,?)");
                args.addAll(Arrays.asList(batch.get(j)));
            }
            jdbc.update(sql.toString(), args.toArray());
        }
        return unique.size();
    }

    /** 元数据检索：关键字匹配名称/描述/ID，可按类型与需求过滤。 */
    public List<Map<String, Object>> metadata(String keyword, String type, String demandId, int limit) {
        StringBuilder sql = new StringBuilder("SELECT asset_id, asset_type, asset_name, biz_desc, owner_id, "
                + "security_level, technical_meta, update_time FROM metadata_asset WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(keyword)) {
            sql.append(" AND (asset_name LIKE ? OR biz_desc LIKE ? OR asset_id LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (StringUtils.hasText(type)) {
            sql.append(" AND asset_type=?");
            args.add(type);
        }
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND JSON_UNQUOTE(JSON_EXTRACT(technical_meta, '$.demandId'))=?");
            args.add(demandId);
        }
        sql.append(" ORDER BY update_time DESC, asset_id LIMIT ?");
        args.add(Math.min(Math.max(limit, 1), 500));
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("assetId", row.get("asset_id"));
            vo.put("assetType", row.get("asset_type"));
            vo.put("assetName", row.get("asset_name"));
            vo.put("bizDesc", row.get("biz_desc"));
            vo.put("ownerId", row.get("owner_id"));
            vo.put("securityLevel", row.get("security_level"));
            Object tm = row.get("technical_meta");
            Map<String, Object> parsed = parseJson(tm);
            vo.put("technicalMeta", parsed);
            if (parsed.get("kind") != null) {
                vo.put("kind", parsed.get("kind"));
            }
            vo.put("updateTime", row.get("update_time"));
            out.add(vo);
        }
        return out;
    }

    /** 血缘查询：按需求 / 资产 / 字段 过滤，返回边与相关资产；assetId 为字段资产（FR_/FS_）时回溯到父资产与字段。 */
    public Map<String, Object> lineage(String demandId, String assetId, String field) {
        String[] fieldAsset = resolveFieldAsset(assetId);
        StringBuilder sql = new StringBuilder("SELECT lineage_id, line_type, src_asset, src_field, dst_asset, "
                + "dst_field, field_name, demand_id, job_id, batch_no, transform_ref, create_time "
                + "FROM data_lineage WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id=?");
            args.add(demandId);
        }
        if (fieldAsset != null) {
            sql.append(" AND ((src_asset=? AND src_field=?) OR (dst_asset=? AND dst_field=?))");
            args.add(fieldAsset[0]);
            args.add(fieldAsset[1]);
            args.add(fieldAsset[0]);
            args.add(fieldAsset[1]);
        } else {
            if (StringUtils.hasText(assetId)) {
                sql.append(" AND (src_asset=? OR dst_asset=?)");
                args.add(assetId);
                args.add(assetId);
            }
            if (StringUtils.hasText(field)) {
                sql.append(" AND (src_field=? OR dst_field=?)");
                args.add(field);
                args.add(field);
            }
        }
        sql.append(" ORDER BY create_time DESC, lineage_id LIMIT 1000");
        List<Map<String, Object>> raw = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> assetIds = new LinkedHashSet<>();
        Set<String> fields = new LinkedHashSet<>();
        for (Map<String, Object> row : raw) {
            Map<String, Object> edge = new LinkedHashMap<>();
            edge.put("lineageId", row.get("lineage_id"));
            edge.put("lineType", row.get("line_type"));
            edge.put("srcAsset", row.get("src_asset"));
            edge.put("srcField", row.get("src_field"));
            edge.put("dstAsset", row.get("dst_asset"));
            edge.put("dstField", row.get("dst_field"));
            edge.put("fieldName", row.get("field_name"));
            edge.put("demandId", row.get("demand_id"));
            edge.put("jobId", row.get("job_id"));
            edge.put("batchNo", row.get("batch_no"));
            edge.put("transformRef", row.get("transform_ref"));
            edge.put("createTime", row.get("create_time"));
            edges.add(edge);
            if (row.get("src_asset") != null) {
                assetIds.add(String.valueOf(row.get("src_asset")));
            }
            if (row.get("dst_asset") != null) {
                assetIds.add(String.valueOf(row.get("dst_asset")));
            }
            if (StringUtils.hasText(str(row.get("src_field")))) {
                fields.add(str(row.get("src_field")));
            }
            if (StringUtils.hasText(str(row.get("dst_field")))) {
                fields.add(str(row.get("dst_field")));
            }
        }
        if (fieldAsset != null) {
            assetIds.add(assetId);
        }
        Map<String, Map<String, Object>> assets = assetsByIds(assetIds);
        for (Map<String, Object> edge : edges) {
            Map<String, Object> src = assets.get(str(edge.get("srcAsset")));
            Map<String, Object> dst = assets.get(str(edge.get("dstAsset")));
            edge.put("srcAssetName", src == null ? edge.get("srcAsset") : src.get("assetName"));
            edge.put("srcAssetType", src == null ? null : src.get("assetType"));
            edge.put("dstAssetName", dst == null ? edge.get("dstAsset") : dst.get("assetName"));
            edge.put("dstAssetType", dst == null ? null : dst.get("assetType"));
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("edges", edges);
        vo.put("assets", new ArrayList<>(assets.values()));
        vo.put("fields", new ArrayList<>(fields));
        return vo;
    }

    /** 上下游影响分析：从指定资产（可带字段）出发，沿血缘做内存 BFS。 */
    public Map<String, Object> impact(String assetId, String field, String direction) {
        if (!StringUtils.hasText(assetId)) {
            throw BizException.badRequest("assetId 不能为空");
        }
        String dir = StringUtils.hasText(direction) ? direction.toLowerCase() : "both";
        if (!List.of("upstream", "downstream", "both").contains(dir)) {
            throw BizException.badRequest("direction 仅支持 upstream/downstream/both");
        }
        String[] fieldAsset = resolveFieldAsset(assetId);
        String startAsset = fieldAsset == null ? assetId : fieldAsset[0];
        String startField = fieldAsset != null ? fieldAsset[1]
                : (StringUtils.hasText(field) ? field.trim() : null);
        Map<String, Integer> visited = new LinkedHashMap<>();
        visited.put(nodeKey(startAsset, startField), 0);
        Map<String, Map<String, Object>> usedEdges = new LinkedHashMap<>();
        boolean down = !"upstream".equals(dir);
        boolean up = !"downstream".equals(dir);
        boolean truncated = false;
        List<String[]> frontier = new ArrayList<>();
        frontier.add(new String[]{startAsset, startField});
        for (int depth = 0; depth < MAX_IMPACT_DEPTH && !frontier.isEmpty() && !truncated; depth++) {
            Set<String> frontierAssets = new LinkedHashSet<>();
            for (String[] node : frontier) {
                if (StringUtils.hasText(node[0])) {
                    frontierAssets.add(node[0]);
                }
            }
            List<Map<String, Object>> downEdges = down ? queryEdgesByAssets("src_asset", frontierAssets) : List.of();
            List<Map<String, Object>> upEdges = up ? queryEdgesByAssets("dst_asset", frontierAssets) : List.of();
            List<String[]> next = new ArrayList<>();
            for (String[] node : frontier) {
                if (truncated) {
                    break;
                }
                if (down) {
                    for (Map<String, Object> edge : downEdges) {
                        if (matchesSource(edge, node[0], node[1])
                                && !collectEdge(usedEdges, edge, visited, next, depth, true)) {
                            truncated = true;
                            break;
                        }
                    }
                }
                if (up && !truncated) {
                    for (Map<String, Object> edge : upEdges) {
                        if (matchesTarget(edge, node[0], node[1])
                                && !collectEdge(usedEdges, edge, visited, next, depth, false)) {
                            truncated = true;
                            break;
                        }
                    }
                }
            }
            frontier = next;
        }
        Set<String> assetIds = visited.keySet().stream().map(k -> k.split("\\|", 2)[0]).collect(Collectors.toSet());
        if (fieldAsset != null) {
            assetIds.add(assetId);
        }
        Map<String, Map<String, Object>> assets = assetsByIds(assetIds);
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : visited.entrySet()) {
            String[] parts = e.getKey().split("\\|", 2);
            Map<String, Object> asset = assets.get(parts[0]);
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("assetId", parts[0]);
            node.put("field", parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null);
            node.put("depth", e.getValue());
            node.put("assetName", asset == null ? parts[0] : asset.get("assetName"));
            node.put("assetType", asset == null ? null : asset.get("assetType"));
            node.put("bizDesc", asset == null ? null : asset.get("bizDesc"));
            nodes.add(node);
        }
        nodes.sort((a, b) -> Integer.compare((Integer) a.get("depth"), (Integer) b.get("depth")));
        if (fieldAsset != null) {
            Map<String, Object> self = assets.get(assetId);
            for (Map<String, Object> node : nodes) {
                if (Integer.valueOf(0).equals(node.get("depth")) && startAsset.equals(node.get("assetId"))) {
                    node.put("assetId", assetId);
                    node.put("assetName", self == null ? assetId : self.get("assetName"));
                    node.put("assetType", self == null ? null : self.get("assetType"));
                    node.put("bizDesc", self == null ? null : self.get("bizDesc"));
                }
            }
        }
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> demandIds = new LinkedHashSet<>();
        for (Map<String, Object> edge : usedEdges.values()) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("lineageId", edge.get("lineage_id"));
            vo.put("lineType", edge.get("line_type"));
            vo.put("srcAsset", edge.get("src_asset"));
            vo.put("srcField", edge.get("src_field"));
            vo.put("dstAsset", edge.get("dst_asset"));
            vo.put("dstField", edge.get("dst_field"));
            vo.put("demandId", edge.get("demand_id"));
            vo.put("transformRef", edge.get("transform_ref"));
            edges.add(vo);
            if (StringUtils.hasText(str(edge.get("demand_id")))) {
                demandIds.add(str(edge.get("demand_id")));
            }
        }
        List<Map<String, Object>> demands = new ArrayList<>();
        List<Map<String, Object>> jobs = new ArrayList<>();
        if (!demandIds.isEmpty()) {
            for (CollectDemand d : demandMapper.selectBatchIds(demandIds)) {
                Map<String, Object> vo = new LinkedHashMap<>();
                vo.put("demandId", d.getDemandId());
                vo.put("demandName", d.getDemandName());
                vo.put("status", d.getStatus());
                demands.add(vo);
            }
            for (CollectJob j : jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                    .in(CollectJob::getDemandId, demandIds))) {
                Map<String, Object> vo = new LinkedHashMap<>();
                vo.put("jobId", j.getJobId());
                vo.put("jobName", j.getJobName());
                vo.put("demandId", j.getDemandId());
                vo.put("jobStatus", j.getJobStatus());
                jobs.add(vo);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("assetId", assetId);
        result.put("resolvedAssetId", startAsset);
        result.put("field", startField);
        result.put("direction", dir);
        result.put("truncated", truncated);
        result.put("nodes", nodes);
        result.put("edges", edges);
        result.put("demands", demands);
        result.put("jobs", jobs);
        return result;
    }

    /** 治理概览：资产/血缘统计。 */
    public Map<String, Object> overview() {
        Map<String, Object> vo = new LinkedHashMap<>();
        Long assetTotal = jdbc.queryForObject("SELECT COUNT(1) FROM metadata_asset", Long.class);
        Long lineageTotal = jdbc.queryForObject("SELECT COUNT(1) FROM data_lineage", Long.class);
        Long demandCovered = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT demand_id) FROM data_lineage WHERE demand_id IS NOT NULL", Long.class);
        vo.put("assetTotal", assetTotal == null ? 0 : assetTotal);
        vo.put("lineageTotal", lineageTotal == null ? 0 : lineageTotal);
        vo.put("demandCovered", demandCovered == null ? 0 : demandCovered);
        vo.put("assetsByType", jdbc.queryForList(
                "SELECT asset_type AS type, COUNT(1) AS total FROM metadata_asset GROUP BY asset_type"));
        vo.put("lineagesByType", jdbc.queryForList(
                "SELECT line_type AS type, COUNT(1) AS total FROM data_lineage GROUP BY line_type"));
        return vo;
    }

    /**
     * 字段资产（FR_/FS_）反查：血缘边的端点是「表级资产 + 字段名」，字段资产 ID 不直接出现在边上，
     * 需先映射回（父资产, 字段名）才能命中血缘边；非字段资产或资产不存在时返回 null。
     */
    private String[] resolveFieldAsset(String assetId) {
        if (!StringUtils.hasText(assetId)) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT technical_meta FROM metadata_asset WHERE asset_id=?", assetId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> meta = parseJson(rows.get(0).get("technical_meta"));
        String kind = str(meta.get("kind"));
        if (!"result_field".equals(kind) && !"source_field".equals(kind)) {
            return null;
        }
        String parent = str(meta.get("parentAsset"));
        String fieldName = str(meta.get("fieldName"));
        if (!StringUtils.hasText(fieldName)) {
            fieldName = str(meta.get("column"));
        }
        if (!StringUtils.hasText(parent) || !StringUtils.hasText(fieldName)) {
            return null;
        }
        return new String[]{parent, fieldName};
    }

    /** 按端点索引（idx_src / idx_dst）批量查询血缘边，避免全表扫描与行数截断。 */
    private List<Map<String, Object>> queryEdgesByAssets(String column, Set<String> assetIds) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (assetIds == null || assetIds.isEmpty()) {
            return out;
        }
        List<String> ids = new ArrayList<>(assetIds);
        for (int i = 0; i < ids.size(); i += BATCH_SIZE) {
            List<String> batch = ids.subList(i, Math.min(i + BATCH_SIZE, ids.size()));
            String placeholders = batch.stream().map(x -> "?").collect(Collectors.joining(","));
            out.addAll(jdbc.queryForList("SELECT lineage_id, line_type, src_asset, src_field, dst_asset, dst_field, "
                    + "field_name, demand_id, job_id, batch_no, transform_ref, create_time FROM data_lineage "
                    + "WHERE " + column + " IN (" + placeholders + ")", batch.toArray()));
        }
        return out;
    }

    /** 记录命中的边并登记下一跳节点；边数达到上限时返回 false，由调用方标记 truncated。 */
    private boolean collectEdge(Map<String, Map<String, Object>> usedEdges, Map<String, Object> edge,
                                Map<String, Integer> visited, List<String[]> next, int depth, boolean downstream) {
        String nextAsset = str(downstream ? edge.get("dst_asset") : edge.get("src_asset"));
        if (!StringUtils.hasText(nextAsset)) {
            return true;
        }
        String nextFieldRaw = str(downstream ? edge.get("dst_field") : edge.get("src_field"));
        String nextField = StringUtils.hasText(nextFieldRaw) ? nextFieldRaw : null;
        String id = str(edge.get("lineage_id"));
        if (!usedEdges.containsKey(id)) {
            if (usedEdges.size() >= MAX_IMPACT_EDGES) {
                return false;
            }
            usedEdges.put(id, edge);
        }
        String key = nodeKey(nextAsset, nextField);
        if (!visited.containsKey(key)) {
            visited.put(key, depth + 1);
            next.add(new String[]{nextAsset, nextField});
        }
        return true;
    }

    /**
     * 清理需求专属孤儿资产：本需求下本次未再写入的 需求/结果表/结果字段 资产
     * （映射删除、物理列或表键改名后旧 ID 会残留）。源字段与数据源资产跨需求共享，不在此清理。
     */
    private int removeDemandOrphanAssets(String demandId, List<String> keepIds) {
        StringBuilder sql = new StringBuilder("DELETE FROM metadata_asset WHERE "
                + "JSON_UNQUOTE(JSON_EXTRACT(technical_meta,'$.demandId'))=? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(technical_meta,'$.kind')) "
                + "IN ('demand','result_table','result_field')");
        List<Object> args = new ArrayList<>();
        args.add(demandId);
        for (int i = 0; i < keepIds.size(); i += 1000) {
            List<String> chunk = keepIds.subList(i, Math.min(i + 1000, keepIds.size()));
            sql.append(" AND asset_id NOT IN (");
            for (int j = 0; j < chunk.size(); j++) {
                sql.append(j == 0 ? "?" : ",?");
                args.add(chunk.get(j));
            }
            sql.append(")");
        }
        return jdbc.update(sql.toString(), args.toArray());
    }

    /**
     * 全量同步后的全局孤儿清理：
     * 1）需求已不存在的 需求/结果表/结果字段 资产；
     * 2）无任何 FIELD 边引用的源字段资产；
     * 3）无需求引用且无血缘边引用的数据源资产。
     */
    private int removeGlobalOrphanAssets() {
        int removed = jdbc.update("DELETE FROM metadata_asset WHERE "
                + "JSON_UNQUOTE(JSON_EXTRACT(technical_meta,'$.kind')) IN ('demand','result_table','result_field') "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(technical_meta,'$.demandId')) IS NOT NULL "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(technical_meta,'$.demandId')) "
                + "NOT IN (SELECT demand_id FROM collect_demand)");
        removed += jdbc.update("DELETE FROM metadata_asset WHERE "
                + "JSON_UNQUOTE(JSON_EXTRACT(technical_meta,'$.kind'))='source_field' "
                + "AND NOT EXISTS (SELECT 1 FROM data_lineage d WHERE "
                + "d.src_field = JSON_UNQUOTE(JSON_EXTRACT(metadata_asset.technical_meta,'$.fieldName')) "
                + "AND (d.src_asset = JSON_UNQUOTE(JSON_EXTRACT(metadata_asset.technical_meta,'$.parentAsset')) "
                + "OR d.src_asset = SUBSTRING(JSON_UNQUOTE(JSON_EXTRACT(metadata_asset.technical_meta,'$.parentAsset')), 3)))");
        removed += jdbc.update("DELETE FROM metadata_asset WHERE asset_type='数据源' "
                + "AND NOT EXISTS (SELECT 1 FROM collect_demand c "
                + "WHERE c.source_id = SUBSTRING(metadata_asset.asset_id, 3)) "
                + "AND NOT EXISTS (SELECT 1 FROM data_lineage l WHERE l.src_asset = metadata_asset.asset_id "
                + "OR l.src_asset = SUBSTRING(metadata_asset.asset_id, 3))");
        if (removed > 0) {
            log.info("元数据孤儿资产清理完成，共删除 {} 个", removed);
        }
        return removed;
    }

    private boolean matchesSource(Map<String, Object> edge, String curAsset, String curField) {
        if (!curAsset.equals(str(edge.get("src_asset")))) {
            return false;
        }
        return !StringUtils.hasText(curField) || curField.equals(str(edge.get("src_field")));
    }

    private boolean matchesTarget(Map<String, Object> edge, String curAsset, String curField) {
        if (!curAsset.equals(str(edge.get("dst_asset")))) {
            return false;
        }
        return !StringUtils.hasText(curField) || curField.equals(str(edge.get("dst_field")));
    }

    private Map<String, Map<String, Object>> assetsByIds(Set<String> ids) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        String placeholders = ids.stream().map(i -> "?").collect(Collectors.joining(","));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT asset_id, asset_type, asset_name, biz_desc, "
                + "owner_id, security_level, technical_meta FROM metadata_asset WHERE asset_id IN (" + placeholders + ")",
                ids.toArray());
        for (Map<String, Object> row : rows) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("assetId", row.get("asset_id"));
            vo.put("assetType", row.get("asset_type"));
            vo.put("assetName", row.get("asset_name"));
            vo.put("bizDesc", row.get("biz_desc"));
            vo.put("ownerId", row.get("owner_id"));
            vo.put("securityLevel", row.get("security_level"));
            vo.put("technicalMeta", parseJson(row.get("technical_meta")));
            out.put(String.valueOf(row.get("asset_id")), vo);
        }
        return out;
    }

    private String nodeKey(String assetId, String field) {
        return assetId + "|" + (field == null ? "" : field);
    }

    private Map<String, Object> parseJson(Object raw) {
        if (raw == null) {
            return new LinkedHashMap<>();
        }
        try {
            String text = raw instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(raw);
            if (!StringUtils.hasText(text)) {
                return new LinkedHashMap<>();
            }
            return objectMapper.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("元数据序列化失败", e);
        }
    }

    private String md5Short(String text) {
        return DigestUtils.md5DigestAsHex(text.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private String truncate(String v, int len) {
        if (v == null) {
            return null;
        }
        return v.length() <= len ? v : v.substring(0, len);
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
