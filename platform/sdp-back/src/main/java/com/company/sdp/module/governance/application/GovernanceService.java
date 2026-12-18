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
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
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
        for (CollectDemand demand : demands) {
            int[] r = syncOne(demand);
            assetCount += r[0];
            lineageCount += r[1];
        }
        auditService.record("governance", "lineage_sync", StringUtils.hasText(demandId) ? demandId : "ALL",
                "同步元数据 " + demands.size() + " 个需求，资产 " + assetCount + " 个，血缘 " + lineageCount + " 条");
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demands", demands.size());
        vo.put("assets", assetCount);
        vo.put("lineages", lineageCount);
        return vo;
    }

    private int[] syncOne(CollectDemand demand) {
        String demandId = demand.getDemandId();
        int assets = 0;
        int lineages = 0;
        String demandAsset = "D_" + demandId;
        upsertAsset(demandAsset, "需求", demand.getDemandName(),
                StringUtils.hasText(demand.getRemark()) ? demand.getRemark() : "采集需求",
                demand.getOwnerId(), "内部", json(Map.of("kind", KIND_DEMAND, "demandId", demandId,
                        "status", demand.getStatus() == null ? "" : demand.getStatus())));
        assets++;

        DataSourceEntity source = StringUtils.hasText(demand.getSourceId())
                ? sourceMapper.selectById(demand.getSourceId()) : null;
        String sourceAsset = source == null ? null : "S_" + source.getSourceId();
        if (source != null) {
            upsertAsset(sourceAsset, "数据源", source.getSourceName(),
                    StringUtils.hasText(source.getAuthBasis()) ? source.getAuthBasis() : "数据源",
                    source.getOwnerId(), "内部", json(Map.of("kind", KIND_SOURCE,
                            "sourceId", source.getSourceId(),
                            "sourceType", source.getSourceType() == null ? "" : source.getSourceType())));
            assets++;
        }

        List<ResultTableMeta> metas = resultTableService.listByDemand(demandId);
        Map<String, ResultTableMeta> metaByKey = new LinkedHashMap<>();
        for (ResultTableMeta m : metas) {
            metaByKey.put(ResultTableService.normalizeTableKey(m.getTableKey()), m);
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
            tech.put("columnCount", meta == null ? 0 : resultTableService.columnsOfMeta(meta).size());
            upsertAsset(tableAsset, "结果表", displayName, tableName, demand.getOwnerId(),
                    "内部", json(tech));
            assets++;
        }

        // 先清理该需求历史血缘，再按当前映射重建
        jdbc.update("DELETE FROM data_lineage WHERE demand_id=?", demandId);

        for (Map.Entry<String, String> entry : tableAssetByKey.entrySet()) {
            String key = entry.getKey();
            String tableAsset = entry.getValue();
            lineages += insertLineage("DEMAND", demandAsset, null, tableAsset, null,
                    StringUtils.hasText(key) ? key : "默认结果表", demandId, null, null, null,
                    "DEMAND|" + demandId + "|" + key);
            if (sourceAsset != null) {
                lineages += insertLineage("TABLE", sourceAsset, null, tableAsset, null,
                        StringUtils.hasText(key) ? key : "默认结果表", demandId, null, null, null,
                        "TABLE|" + demand.getSourceId() + "|" + demandId + "|" + key);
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
            String resultFieldAsset = "FR_" + md5Short(tableName + "." + resultField);
            Map<String, Object> rfTech = new LinkedHashMap<>();
            rfTech.put("kind", "result_field");
            rfTech.put("demandId", demandId);
            rfTech.put("tableKey", key);
            rfTech.put("tableName", tableName);
            rfTech.put("fieldName", resultField);
            rfTech.put("dataType", m.getDataType());
            rfTech.put("transformRule", m.getTransformRule());
            rfTech.put("validateRule", m.getValidateRule());
            rfTech.put("parentAsset", tableAsset);
            upsertAsset(resultFieldAsset, "字段", resultField,
                    StringUtils.hasText(m.getBizMeaning()) ? m.getBizMeaning() : tableName + "." + resultField,
                    demand.getOwnerId(), "内部", json(rfTech));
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
                upsertAsset(sourceFieldAsset, "字段", sourceField, base + "." + sourceField,
                        source == null ? demand.getOwnerId() : source.getOwnerId(), "内部", json(sfTech));
                assets++;

                Map<String, Object> edgeDetail = new LinkedHashMap<>();
                edgeDetail.put("kind", "field_mapping");
                edgeDetail.put("sourceFieldAsset", sourceFieldAsset);
                edgeDetail.put("resultFieldAsset", resultFieldAsset);
                edgeDetail.put("dataType", m.getDataType());
                edgeDetail.put("transformRule", m.getTransformRule());
                edgeDetail.put("validateRule", m.getValidateRule());
                lineages += insertLineage("FIELD", sourceAsset != null ? sourceAsset : demand.getSourceId(),
                        sourceField, tableAsset, resultField, resultField, demandId, null, null,
                        m.getMappingId(),
                        "FIELD|" + demandId + "|" + key + "|" + resultField + "|" + sourceField);
            }
        }
        return new int[]{assets, lineages};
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

    private int insertLineage(String lineType, String srcAsset, String srcField, String dstAsset, String dstField,
                              String fieldName, String demandId, String jobId, String batchNo,
                              String transformRef, String seed) {
        String id = "L" + md5Short(seed);
        jdbc.update("INSERT INTO data_lineage(lineage_id, line_type, src_asset, src_field, dst_asset, dst_field, "
                        + "field_name, demand_id, job_id, batch_no, transform_ref) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                id, lineType, srcAsset, srcField, dstAsset, dstField, fieldName, demandId, jobId, batchNo, transformRef);
        return 1;
    }

    private void upsertAsset(String assetId, String assetType, String assetName, String bizDesc,
                             String ownerId, String securityLevel, String technicalMeta) {
        jdbc.update("INSERT INTO metadata_asset(asset_id, asset_type, asset_name, biz_desc, owner_id, "
                        + "security_level, technical_meta, create_time, update_time) VALUES(?,?,?,?,?,?,?,NOW(3),NOW(3)) "
                        + "ON DUPLICATE KEY UPDATE asset_type=VALUES(asset_type), asset_name=VALUES(asset_name), "
                        + "biz_desc=VALUES(biz_desc), owner_id=VALUES(owner_id), security_level=VALUES(security_level), "
                        + "technical_meta=VALUES(technical_meta), update_time=NOW(3)",
                assetId, assetType, truncate(assetName, 128), truncate(bizDesc, 255), ownerId, securityLevel,
                technicalMeta);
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

    /** 血缘查询：按需求 / 资产 / 字段 过滤，返回边与相关资产。 */
    public Map<String, Object> lineage(String demandId, String assetId, String field) {
        StringBuilder sql = new StringBuilder("SELECT lineage_id, line_type, src_asset, src_field, dst_asset, "
                + "dst_field, field_name, demand_id, job_id, batch_no, transform_ref, create_time "
                + "FROM data_lineage WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id=?");
            args.add(demandId);
        }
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
        List<Map<String, Object>> raw = jdbc.queryForList(
                "SELECT lineage_id, line_type, src_asset, src_field, dst_asset, dst_field, field_name, "
                        + "demand_id, job_id, batch_no, transform_ref, create_time FROM data_lineage "
                        + "ORDER BY create_time DESC LIMIT 5000");
        String startField = StringUtils.hasText(field) ? field.trim() : null;
        String startKey = nodeKey(assetId, startField);
        Map<String, Integer> visited = new LinkedHashMap<>();
        visited.put(startKey, 0);
        Deque<String[]> queue = new ArrayDeque<>();
        queue.add(new String[]{assetId, startField, "0"});
        Set<String> usedLineage = new LinkedHashSet<>();
        boolean down = !"upstream".equals(dir);
        boolean up = !"downstream".equals(dir);
        while (!queue.isEmpty()) {
            String[] cur = queue.poll();
            String curAsset = cur[0];
            String curField = cur[1];
            int depth = Integer.parseInt(cur[2]);
            if (depth >= 6) {
                continue;
            }
            for (Map<String, Object> edge : raw) {
                if (down && matchesSource(edge, curAsset, curField)) {
                    String nextAsset = str(edge.get("dst_asset"));
                    String nextField = StringUtils.hasText(str(edge.get("dst_field"))) ? str(edge.get("dst_field")) : null;
                    if (StringUtils.hasText(nextAsset)) {
                        String key = nodeKey(nextAsset, nextField);
                        usedLineage.add(str(edge.get("lineage_id")));
                        if (!visited.containsKey(key)) {
                            visited.put(key, depth + 1);
                            queue.add(new String[]{nextAsset, nextField, String.valueOf(depth + 1)});
                        }
                    }
                }
                if (up && matchesTarget(edge, curAsset, curField)) {
                    String nextAsset = str(edge.get("src_asset"));
                    String nextField = StringUtils.hasText(str(edge.get("src_field"))) ? str(edge.get("src_field")) : null;
                    if (StringUtils.hasText(nextAsset)) {
                        String key = nodeKey(nextAsset, nextField);
                        usedLineage.add(str(edge.get("lineage_id")));
                        if (!visited.containsKey(key)) {
                            visited.put(key, depth + 1);
                            queue.add(new String[]{nextAsset, nextField, String.valueOf(depth + 1)});
                        }
                    }
                }
            }
        }
        Set<String> assetIds = visited.keySet().stream().map(k -> k.split("\\|", 2)[0]).collect(Collectors.toSet());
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
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> demandIds = new LinkedHashSet<>();
        for (Map<String, Object> edge : raw) {
            if (!usedLineage.contains(str(edge.get("lineage_id")))) {
                continue;
            }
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
        result.put("field", startField);
        result.put("direction", dir);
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
