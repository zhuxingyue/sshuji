package com.company.sdp.module.result.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.compliance.application.UsagePolicyService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.FieldMapping;
import com.company.sdp.module.result.entity.ExportRecord;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.infrastructure.ExportStorage;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.result.mapper.ExportRecordMapper;
import com.company.sdp.security.DataScopeService;
import com.company.sdp.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * M4：结果查询（按需求独立结果表 + keyset 游标）与导出（审批门禁 + 脱敏 + MinIO）。
 * 需求与结果表 1:1：table_name 由规则生成，display_name 为需求填写的表名（仅描述）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResultAppService {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** 采集时间保留毫秒，keyset 分页的 lastTime 游标需要完整精度 */
    private static final DateTimeFormatter PRECISE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    /** 页面展示与导出 CSV 统一使用秒级时间格式 */
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ResultRepository resultRepository;
    private final ResultTableService resultTableService;
    private final ExportRecordMapper exportRecordMapper;
    private final ExportStorage exportStorage;
    private final DemandAppService demandAppService;
    private final MaskingService maskingService;
    private final UsagePolicyService usagePolicyService;
    private final AuditService auditService;
    private final DataScopeService dataScopeService;

    private static final java.util.regex.Pattern TABLE_KEY_PATTERN =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_]{1,40}$");

    /** 采集结果表清单：需求 ↔ 表 1:N，含子表键、描述名、物理表名、行数与字段映射。 */
    public List<Map<String, Object>> tables() {
        Map<String, List<ResultTableMeta>> metasByDemand = new LinkedHashMap<>();
        for (ResultTableMeta meta : resultTableService.listAll()) {
            metasByDemand.computeIfAbsent(meta.getDemandId(), k -> new ArrayList<>()).add(meta);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> emitted = new LinkedHashSet<>();
        Set<String> visible = dataScopeService.visibleDemandIds();
        // 质量隔离提示：按需求统计已隔离批次数，供页面提示查询/导出已排除的数据
        Map<String, Integer> isolatedByDemand = resultRepository.isolatedBatchCountByDemand();
        for (CollectDemand demand : demandAppService.effectiveList()) {
            if (visible != null && !visible.contains(demand.getDemandId())) {
                continue;
            }
            emitTables(demand, metasByDemand.get(demand.getDemandId()), emitted, out, isolatedByDemand);
        }
        // 已归档等不在 effectiveList 里的历史需求：只要建过表也展示
        for (Map.Entry<String, List<ResultTableMeta>> entry : metasByDemand.entrySet()) {
            boolean handled = entry.getValue().stream()
                    .anyMatch(m -> emitted.contains(m.getDemandId() + "|"
                            + ResultTableService.normalizeTableKey(m.getTableKey())));
            if (handled) {
                continue;
            }
            if (visible != null && !visible.contains(entry.getKey())) {
                continue;
            }
            CollectDemand demand;
            try {
                demand = demandAppService.require(entry.getKey());
            } catch (Exception e) {
                continue;
            }
            emitTables(demand, entry.getValue(), emitted, out, isolatedByDemand);
        }
        return out;
    }

    private void emitTables(CollectDemand demand, List<ResultTableMeta> metas, Set<String> emitted,
                            List<Map<String, Object>> out, Map<String, Integer> isolatedByDemand) {
        Map<String, ResultTableMeta> metaByKey = new LinkedHashMap<>();
        if (metas != null) {
            for (ResultTableMeta meta : metas) {
                metaByKey.put(ResultTableService.normalizeTableKey(meta.getTableKey()), meta);
            }
        }
        Set<String> keys = new LinkedHashSet<>();
        try {
            for (DemandApi.Mapping m : demandAppService.mappingSnapshot(demand.getDemandId())) {
                keys.add(DemandApi.normalizeTableKey(m.tableKey()));
            }
        } catch (Exception ignored) {
            // 字段映射读取失败时仅展示已建表元数据
        }
        keys.addAll(metaByKey.keySet());
        if (keys.isEmpty()) {
            keys.add("");
        }
        for (String key : keys) {
            if (!emitted.add(demand.getDemandId() + "|" + key)) {
                continue;
            }
            out.add(tableVo(demand, key, metaByKey.get(key), isolatedByDemand));
        }
    }

    private Map<String, Object> tableVo(CollectDemand demand, String tableKey, ResultTableMeta meta,
                                        Map<String, Integer> isolatedByDemand) {
        String key = ResultTableService.normalizeTableKey(tableKey);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("key", ResultTableService.metaIdOf(demand.getDemandId(), key));
        vo.put("demandId", demand.getDemandId());
        vo.put("demandName", demand.getDemandName());
        vo.put("demandStatus", demand.getStatus());
        vo.put("tableKey", key);
        vo.put("sourceTable", meta != null ? meta.getSourceTable() : (key.isEmpty() ? null : key));
        vo.put("tableName", meta == null ? ResultTableService.tableNameOf(demand.getDemandId(), key) : meta.getTableName());
        vo.put("displayName", meta == null
                ? ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key)
                : meta.getDisplayName());
        vo.put("built", meta != null);
        vo.put("rowCount", meta == null ? 0L : meta.getRowCount());
        vo.put("lastBatch", meta == null ? null : meta.getLastBatch());
        vo.put("lastCollectTime", meta == null ? null : meta.getLastCollectTime());
        List<ResultTableService.ColumnDef> columns =
                meta == null ? List.of() : resultTableService.columnsOfMeta(meta);
        vo.put("columnCount", columns.size());
        vo.put("columns", columns);
        // FR-08：需求声明的用途 / 共享上限 / 出境评估，导出前供页面预校验与提示
        vo.put("usageLimit", usagePolicyService.parseUsageLimit(demand.getUsageLimit()));
        vo.put("shareScope", StringUtils.hasText(demand.getShareScope())
                ? demand.getShareScope() : UsagePolicyService.DEFAULT_SHARE_SCOPE);
        vo.put("crossBorder", demand.getCrossBorder() != null && demand.getCrossBorder() == 1);
        vo.put("crossBorderStatus", StringUtils.hasText(demand.getCrossBorderStatus())
                ? demand.getCrossBorderStatus() : "未评估");
        // 已隔离批次数：>0 时查询与导出会自动排除这些批次的数据
        vo.put("isolatedBatchCount", isolatedByDemand == null
                ? 0 : isolatedByDemand.getOrDefault(demand.getDemandId(), 0));
        return vo;
    }

    /**
     * 历史需求补建结果表并回填（幂等）：V5 之前已完成的需求只有宽表数据，页面首次访问时迁移；
     * 多结果表需求按字段映射的 tableKey 分组分别建表。
     */
    public Map<String, Object> syncTables() {
        int created = 0;
        int exists = 0;
        for (CollectDemand demand : demandAppService.effectiveList()) {
            Map<String, List<DemandApi.Mapping>> grouped = new LinkedHashMap<>();
            for (DemandApi.Mapping m : demandAppService.mappingSnapshot(demand.getDemandId())) {
                String key = DemandApi.normalizeTableKey(m.tableKey());
                grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
            }
            if (grouped.isEmpty()) {
                grouped.put("", List.of());
            }
            for (Map.Entry<String, List<DemandApi.Mapping>> entry : grouped.entrySet()) {
                String key = entry.getKey();
                boolean built = resultTableService.get(demand.getDemandId(), key) != null;
                resultTableService.ensureTable(demand.getDemandId(), key, key.isEmpty() ? null : key,
                        ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key),
                        entry.getValue());
                if (built) {
                    exists++;
                } else {
                    created++;
                }
            }
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("created", created);
        vo.put("exists", exists);
        return vo;
    }

    public PageResult<Map<String, Object>> page(String demandId, String tableKey, LocalDateTime start, LocalDateTime end,
                                                LocalDateTime lastTime, Long lastId, int pageSize) {
        if (!StringUtils.hasText(demandId)) {
            throw BizException.badRequest("demandId 不能为空");
        }
        dataScopeService.assertCanReadDemand(demandId);
        String key = resolveTableKey(tableKey);
        ResultTableMeta meta = resultTableService.get(demandId, key);
        if (meta == null) {
            // 未建表的需求（V5 上线前的历史数据）：先按规则建表并回填，再返回数据；未通过审核的需求不建表
            CollectDemand demand = demandAppService.require(demandId);
            if (!List.of(DemandStateMachine.DEVELOPING, DemandStateMachine.COLLECTING, DemandStateMachine.DONE)
                    .contains(demand.getStatus())) {
                return PageResult.of(List.of(), 0, 1, pageSize);
            }
            List<DemandApi.Mapping> snapshot = demandAppService.mappingSnapshot(demandId, key);
            if (snapshot.isEmpty()) {
                throw BizException.conflict("结果表未配置字段映射：" + (key.isEmpty() ? "默认表" : key));
            }
            meta = resultTableService.ensureTable(demandId, key, key.isEmpty() ? null : key,
                    ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key),
                    snapshot);
            if (meta == null) {
                return PageResult.of(List.of(), 0, 1, pageSize);
            }
        }
        final ResultTableMeta tableMeta = meta;
        List<ResultTableService.ColumnDef> columns = resultTableService.columnsOfMeta(tableMeta);
        PageResult<Map<String, Object>> raw = resultRepository.pageResults(
                demandId, tableMeta.getTableName(), start, end, lastTime, lastId, pageSize);
        List<Map<String, Object>> list = raw.getList().stream()
                .map(row -> toVo(tableMeta, columns, row))
                .toList();
        return PageResult.of(list, raw.getTotal(), raw.getPage(), raw.getPageSize());
    }

    /** 单条结果详情（结果详情页）。 */
    public Map<String, Object> detail(String demandId, String tableKey, long resultId) {
        dataScopeService.assertCanReadDemand(demandId);
        String key = resolveTableKey(tableKey);
        ResultTableMeta meta = requireMeta(demandId, key);
        Map<String, Object> row = resultRepository.findResult(meta.getTableName(), resultId);
        if (row == null) {
            throw BizException.notFound("采集结果不存在：" + resultId);
        }
        // 质量隔离：已隔离批次的数据不可查看，需在质量治理页放行
        Object batchNo = row.get("batch_no");
        if (resultRepository.isBatchIsolated(demandId, batchNo == null ? null : String.valueOf(batchNo))) {
            throw BizException.forbidden("该结果所属批次已被质量治理隔离，暂不可查看；如需查看请在「质量治理 → 批次列表」放行");
        }
        Map<String, Object> vo = toVo(meta, resultTableService.columnsOfMeta(meta), row);
        vo.put("tableName", meta.getTableName());
        vo.put("displayName", meta.getDisplayName());
        vo.put("tableKey", key);
        vo.put("mapping", mapping(demandId, key));
        return vo;
    }

    /** 字段映射关系（resultField ↔ sourceField ↔ 物理列），按结果表过滤。 */
    public List<Map<String, Object>> mapping(String demandId, String tableKey) {
        dataScopeService.assertCanReadDemand(demandId);
        String key = resolveTableKey(tableKey);
        ResultTableMeta meta = resultTableService.get(demandId, key);
        Map<String, String> columnByField = new HashMap<>();
        if (meta != null) {
            for (ResultTableService.ColumnDef c : resultTableService.columnsOfMeta(meta)) {
                columnByField.put(c.resultField(), c.column());
            }
        }
        List<FieldMapping> mappings = demandAppService.mappings(demandId, key);
        List<Map<String, Object>> list = new ArrayList<>(mappings.size());
        for (FieldMapping m : mappings) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("resultField", m.getResultField());
            vo.put("sourceField", m.getSourceField());
            vo.put("tableKey", m.getTableKey() == null ? "" : m.getTableKey());
            vo.put("dataType", m.getDataType());
            vo.put("bizMeaning", m.getBizMeaning());
            vo.put("required", m.getIsRequired() != null && m.getIsRequired() == 1);
            vo.put("transformRule", m.getTransformRule());
            vo.put("validateRule", m.getValidateRule());
            vo.put("column", columnByField.getOrDefault(m.getResultField(), ""));
            // FR-08：字段数据分级与敏感类型（按物理列名优先、目标字段名回退匹配规则；未命中时为空，前端展示「未分级」）
            String ruleColumn = StringUtils.hasText(columnByField.get(m.getResultField()))
                    ? columnByField.get(m.getResultField()) : m.getSourceField();
            vo.put("securityLevel", maskingService.levelOfColumn(ruleColumn, m.getResultField()));
            vo.put("sensitiveType", maskingService.sensitiveTypeOfColumn(ruleColumn, m.getResultField()));
            list.add(vo);
        }
        return list;
    }

    public List<Map<String, Object>> quality(String demandId) {
        dataScopeService.assertCanReadDemand(demandId);
        return resultRepository.latestQuality(demandId);
    }

    /**
     * 结果导出：先按需求声明校验用途 / 共享范围 / 出境评估，再生成脱敏 CSV 并登记导出记录。
     * 不引入导出审批流，超范围或出境未通过的导出直接拦截。
     */
    public Map<String, Object> export(String demandId, String tableKey, LocalDateTime start, LocalDateTime end,
                                      String purpose, String shareScope, boolean crossBorder) {
        CollectDemand demand = demandAppService.require(demandId);
        dataScopeService.assertCanReadDemand(demandId);
        // FR-08 用途与共享限制、出境管控
        usagePolicyService.assertExportAllowed(demand, purpose, shareScope, crossBorder);
        // 主业务线导出权限：需求提交者 / 采集执行者 / 数据治理者 / 管理者具备 result:export；审核者无导出权限
        String key = resolveTableKey(tableKey);
        ResultTableMeta meta = requireMeta(demandId, key);
        List<ResultTableService.ColumnDef> columns = resultTableService.columnsOfMeta(meta);
        // 质量隔离：已隔离批次的数据不参与导出
        List<String> isolatedBatches = resultRepository.isolatedBatchNos(demandId);
        List<Map<String, Object>> rows = resultRepository.exportRows(demandId, meta.getTableName(), start, end, 50000);
        if (rows.isEmpty() && !isolatedBatches.isEmpty()) {
            throw BizException.badRequest("所选范围内无可导出数据：相关批次已被质量治理隔离");
        }
        // 最高分级：规则可按物理列名或目标字段名命中，两者都纳入取最高
        List<String> ruleNames = new ArrayList<>();
        for (ResultTableService.ColumnDef c : columns) {
            ruleNames.add(c.column());
            ruleNames.add(c.resultField());
        }
        String maxLevel = maskingService.maxLevel(ruleNames);
        String exportId = Ids.id("E");
        ExportRecord record = new ExportRecord();
        record.setExportId(exportId);
        record.setDemandId(demandId);
        record.setUserId(SecurityUtils.userId());
        record.setPurpose(purpose.trim());
        record.setShareScope(shareScope.trim());
        record.setCrossBorder(crossBorder ? 1 : 0);
        record.setMaxLevel(maxLevel);
        record.setRowCount(rows.size());
        record.setStatus("生成中");
        record.setCreateTime(LocalDateTime.now());
        exportRecordMapper.insert(record);

        try {
            String fileKey = "export/" + demandId + "/" + exportId + "-" + LocalDateTime.now().format(FILE_TS) + ".csv";
            byte[] content = buildCsv(meta, columns, rows);
            String stored = exportStorage.store(fileKey, content, "text/csv; charset=UTF-8");
            record.setStatus("成功");
            record.setFileKey(stored);
            // 与 MinIO 预签名 URL 的有效期保持一致（30 分钟）
            record.setExpireTime(LocalDateTime.now().plusMinutes(30));
            exportRecordMapper.updateById(record);
            auditService.record("result", "export", demandId,
                    "导出结果表 " + meta.getTableName() + " " + rows.size() + " 行，用途「" + record.getPurpose()
                            + "」，共享范围「" + record.getShareScope() + "」"
                            + (crossBorder ? "，涉及数据出境" : "")
                            + "，最高分级「" + (maxLevel == null ? "未分级" : maxLevel) + "」，文件 " + fileKey
                            + (isolatedBatches.isEmpty() ? "" : "，已排除隔离批次 " + isolatedBatches.size() + " 个"));
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("exportId", exportId);
            vo.put("rowCount", rows.size());
            vo.put("tableName", meta.getTableName());
            vo.put("purpose", record.getPurpose());
            vo.put("shareScope", record.getShareScope());
            vo.put("crossBorder", crossBorder);
            vo.put("maxLevel", maxLevel);
            vo.put("excludedIsolatedBatches", isolatedBatches.size());
            vo.put("fileKey", stored);
            vo.put("url", exportStorage.downloadUrl(stored));
            vo.put("expireTime", record.getExpireTime());
            return vo;
        } catch (Exception e) {
            record.setStatus("失败");
            exportRecordMapper.updateById(record);
            throw new IllegalStateException("导出失败：" + e.getMessage(), e);
        }
    }

    public List<ExportRecord> exports(String demandId) {
        if (StringUtils.hasText(demandId)) {
            dataScopeService.assertCanReadDemand(demandId);
        }
        List<ExportRecord> records = exportRecordMapper.selectList(new LambdaQueryWrapper<ExportRecord>()
                .eq(StringUtils.hasText(demandId), ExportRecord::getDemandId, demandId)
                .orderByDesc(ExportRecord::getCreateTime)
                .last("limit 50"));
        Set<String> visible = dataScopeService.visibleDemandIds();
        if (visible == null) {
            return records;
        }
        return records.stream().filter(r -> visible.contains(r.getDemandId())).toList();
    }

    public Map<String, Object> exportUrl(String exportId) {
        ExportRecord record = exportRecordMapper.selectById(exportId);
        if (record == null || !"成功".equals(record.getStatus())) {
            throw BizException.notFound("导出记录不存在或未完成：" + exportId);
        }
        dataScopeService.assertCanReadDemand(record.getDemandId());
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("exportId", exportId);
        vo.put("url", exportStorage.downloadUrl(record.getFileKey()));
        vo.put("expireTime", record.getExpireTime());
        return vo;
    }

    public List<Map<String, Object>> logs(String jobId, long page, long pageSize) {
        return resultRepository.pageLogs(jobId, null, page, pageSize);
    }

    /** 结果量统计：总量取元数据累计行数，今日量按表汇总（表数量与需求数同阶）。 */
    public Map<String, Object> stats() {
        List<ResultTableMeta> metas = resultTableService.listAll();
        long total = 0;
        long today = 0;
        for (ResultTableMeta meta : metas) {
            total += meta.getRowCount() == null ? 0 : meta.getRowCount();
            try {
                today += resultRepository.countToday(meta.getTableName());
            } catch (Exception e) {
                log.warn("结果表统计失败 table={}: {}", meta.getTableName(), e.getMessage());
            }
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("resultTotal", total);
        map.put("todayResults", today);
        map.put("tableCount", metas.size());
        map.put("jobRuns", resultRepository.jobRuns());
        map.put("failRuns", resultRepository.failedRuns());
        return map;
    }

    /** 近 N 天采集量趋势：合并各结果表统计。 */
    public List<Map<String, Object>> trend(int days) {
        Map<String, Long> agg = new TreeMap<>();
        for (ResultTableMeta meta : resultTableService.listAll()) {
            try {
                for (Map<String, Object> row : resultRepository.dailyTrend(meta.getTableName(), days)) {
                    String day = String.valueOf(row.get("day"));
                    long v = row.get("total") == null ? 0 : ((Number) row.get("total")).longValue();
                    agg.merge(day, v, Long::sum);
                }
            } catch (Exception e) {
                log.warn("结果表趋势统计失败 table={}: {}", meta.getTableName(), e.getMessage());
            }
        }
        List<Map<String, Object>> list = new ArrayList<>(agg.size());
        agg.forEach((day, total) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("day", day);
            row.put("total", total);
            list.add(row);
        });
        return list;
    }

    private Map<String, Object> toVo(ResultTableMeta meta, List<ResultTableService.ColumnDef> columns,
                                     Map<String, Object> row) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("resultId", row.get("result_id"));
        vo.put("demandId", meta.getDemandId());
        vo.put("tableName", meta.getTableName());
        vo.put("jobId", row.get("job_id"));
        vo.put("batchNo", row.get("batch_no"));
        vo.put("traceId", row.get("trace_id"));
        vo.put("collectTime", formatCollectTime(row.get("collect_time")));
        vo.put("watermark", row.get("watermark"));
        vo.put("status", row.get("row_status"));
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> columnData = new LinkedHashMap<>();
        Map<String, String> aliasByColumn = new HashMap<>();
        for (ResultTableService.ColumnDef c : columns) {
            columnData.put(c.column(), row.get(c.column()));
            aliasByColumn.put(c.column(), c.resultField());
        }
        // 脱敏按物理列名（真实数据字段）口径，再映射回目标字段输出
        Map<String, Object> masked = maskingService.maskColumns(columnData, aliasByColumn);
        for (ResultTableService.ColumnDef c : columns) {
            data.put(c.resultField(), masked.get(c.column()));
        }
        vo.put("data", data);
        return vo;
    }

    private String formatCollectTime(Object value) {
        return formatTime(value, PRECISE_TIME);
    }

    private String formatTime(Object value, DateTimeFormatter formatter) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime t) {
            return t.format(formatter);
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime().format(formatter);
        }
        if (value instanceof java.util.Date d) {
            return new java.sql.Timestamp(d.getTime()).toLocalDateTime().format(formatter);
        }
        return String.valueOf(value);
    }

    private byte[] buildCsv(ResultTableMeta meta, List<ResultTableService.ColumnDef> columns,
                            List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("result_id,batch_no,trace_id,collect_time,status");
        for (ResultTableService.ColumnDef c : columns) {
            sb.append(',').append(escape(c.resultField()));
        }
        sb.append('\n');
        for (Map<String, Object> row : rows) {
            Map<String, Object> columnData = new LinkedHashMap<>();
            Map<String, String> aliasByColumn = new HashMap<>();
            for (ResultTableService.ColumnDef c : columns) {
                columnData.put(c.column(), row.get(c.column()));
                aliasByColumn.put(c.column(), c.resultField());
            }
            Map<String, Object> masked = maskingService.maskColumns(columnData, aliasByColumn);
            sb.append(row.get("result_id")).append(',')
                    .append(escape(str(row.get("batch_no")))).append(',')
                    .append(escape(str(row.get("trace_id")))).append(',')
                    .append(escape(formatTime(row.get("collect_time"), DISPLAY_TIME))).append(',')
                    .append(escape(str(row.get("row_status"))));
            for (ResultTableService.ColumnDef c : columns) {
                sb.append(',').append(escape(str(masked.get(c.column()))));
            }
            sb.append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private ResultTableMeta requireMeta(String demandId, String tableKey) {
        String key = resolveTableKey(tableKey);
        ResultTableMeta meta = resultTableService.get(demandId, key);
        if (meta == null) {
            throw BizException.notFound("需求尚未生成采集结果表：" + demandId + (key.isEmpty() ? "" : "·" + key));
        }
        return meta;
    }

    private String resolveTableKey(String tableKey) {
        String key = ResultTableService.normalizeTableKey(tableKey);
        if (!key.isEmpty() && !TABLE_KEY_PATTERN.matcher(key).matches()) {
            throw BizException.badRequest("非法结果表标识：" + tableKey);
        }
        return key;
    }

    private String escape(String v) {
        if (v == null) {
            return "";
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
