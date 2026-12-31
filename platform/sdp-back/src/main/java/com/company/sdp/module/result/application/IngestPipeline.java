package com.company.sdp.module.result.application;

import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.worker.domain.DedupService;
import com.company.sdp.module.worker.domain.FieldMappingEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迭代四 M4.1 批次二：结果入库公共流水线（IngestService 的内部执行体）。
 * 约束链：FieldMappingEngine 映射/校验 → DedupService 两级去重 → ResultTableService 幂等建表/补列 →
 * MaskingService 机密列加密 → ResultRepository 500 行分片写入 → DedupService 登记 → 元数据 touch → 脱敏预览。
 * 采集执行链（CollectExecutor）与外部结果包（IngestService.ingest）共用同一实现，AI/沙箱无旁路直写。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IngestPipeline {

    private final FieldMappingEngine mappingEngine;
    private final DedupService dedupService;
    private final ResultTableService resultTableService;
    private final ResultRepository resultRepository;
    private final MaskingService maskingService;

    /** 单次执行内按结果表缓存建表/列上下文，避免多轮重复检查元数据。 */
    public record TableContext(ResultTableMeta meta, List<ResultTableService.ColumnDef> columns,
                               List<String> columnNames) {
    }

    public record TableCommand(String demandId, String demandName, String resultTableName, String tableKey,
                               List<DemandApi.Mapping> mappings, List<Map<String, Object>> rawRows,
                               String jobId, String batchNo, String traceId, String watermark,
                               LocalDateTime collectTime) {
    }

    public record TableOutcome(String tableKey, boolean skippedAllDuplicate, int validCount, int invalidCount,
                               int duplicateCount, int writtenRows, int qualityTotal, int qualityPass,
                               List<Map<String, Object>> preview, int transformMs, int writeMs) {
    }

    /**
     * 单结果表入库：映射 → 去重 → 建表缓存 → 行构造（加密 + row_status）→ 分片写入 → 登记去重 → touch → 预览。
     * 全部行均为重复数据时不写结果表，返回 skippedAllDuplicate=true 由调用方推进水位。
     */
    public TableOutcome ingestTable(TableCommand cmd, Map<String, TableContext> tableCache, int previewLimit) {
        String tableKey = DemandApi.normalizeTableKey(cmd.tableKey());
        List<Map<String, Object>> cleanRows = stripMarkers(cmd.rawRows());
        long transformStart = System.currentTimeMillis();
        FieldMappingEngine.TransformResult transformed = mappingEngine.transform(cmd.mappings(), cleanRows);
        // 去重范围按结果表隔离：默认表 demandId，子表 demandId:tableKey
        String scope = scopeOf(cmd.demandId(), tableKey);
        DedupService.DedupResult deduped = dedupService.filter(scope, transformed, cmd.mappings());
        int transformMs = (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - transformStart);
        int validCount = transformed.validCount();
        int invalidCount = transformed.invalidCount();
        int duplicateCount = deduped.duplicateCount();
        if (deduped.rows().isEmpty()) {
            log.info("需求 {} 结果表 {} {} 行均为重复数据，跳过后继处理",
                    cmd.demandId(), tableKey.isEmpty() ? "默认" : tableKey, transformed.total());
            return new TableOutcome(tableKey, true, validCount, invalidCount, duplicateCount,
                    0, 0, 0, List.of(), transformMs, 0);
        }
        // 需求 ↔ 采集结果表 1:N：按结果表分别建表/补列，同一执行内缓存表上下文
        TableContext ctx = tableCache.get(tableKey);
        if (ctx == null) {
            String displayName = ResultTableService.displayNameOf(
                    cmd.resultTableName(), cmd.demandName(), tableKey);
            ResultTableMeta meta = resultTableService.ensureTable(cmd.demandId(), tableKey,
                    tableKey.isEmpty() ? null : tableKey, displayName, cmd.mappings());
            List<ResultTableService.ColumnDef> columns = resultTableService.columnsOfMeta(meta);
            List<String> columnNames = columns.stream().map(ResultTableService.ColumnDef::column).toList();
            ctx = new TableContext(meta, columns, columnNames);
            tableCache.put(tableKey, ctx);
        }
        // 脱敏规则口径：物理列名优先，其次目标字段（保持历史按列名配置的规则继续生效）
        Map<String, String> aliasByColumn = new LinkedHashMap<>();
        for (ResultTableService.ColumnDef c : ctx.columns()) {
            aliasByColumn.put(c.column(), c.resultField());
        }
        List<Map<String, Object>> rows = new ArrayList<>(deduped.rows().size());
        for (FieldMappingEngine.Row row : deduped.rows()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("job_id", cmd.jobId());
            r.put("batch_no", cmd.batchNo());
            r.put("trace_id", cmd.traceId());
            r.put("watermark", cmd.watermark());
            r.put("collect_time", cmd.collectTime());
            r.put("data_md5", dedupService.stableMd5(row.data(), cmd.mappings()));
            r.put("row_status", row.valid() ? "正常" : "异常");
            for (ResultTableService.ColumnDef c : ctx.columns()) {
                Object v = row.data().get(c.resultField());
                // 机密级字段入库前加密（不落明文）；去重与质量评分仍按明文口径计算
                r.put(c.column(), v == null ? null
                        : maskingService.encryptIfSecret(c.column(), c.resultField(), String.valueOf(v)));
            }
            rows.add(r);
        }
        long writeStart = System.currentTimeMillis();
        resultRepository.insertResults(ctx.meta().getTableName(), ctx.columnNames(), rows);
        int writeMs = (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - writeStart);
        // 落结果库成功后再登记去重 MD5：写库失败重试不会被判重跳过而丢数据
        dedupService.register(scope, deduped.rows(), cmd.mappings());
        resultTableService.touch(ctx.meta(), cmd.batchNo(), cmd.collectTime(), rows.size());
        List<Map<String, Object>> preview = new ArrayList<>();
        if (previewLimit > 0) {
            for (FieldMappingEngine.Row row : deduped.rows()) {
                if (preview.size() >= previewLimit) {
                    break;
                }
                Map<String, Object> columnData = new LinkedHashMap<>();
                for (ResultTableService.ColumnDef c : ctx.columns()) {
                    columnData.put(c.column(), row.data().get(c.resultField()));
                }
                Map<String, Object> masked = maskingService.maskColumns(columnData, aliasByColumn);
                Map<String, Object> view = new LinkedHashMap<>();
                for (ResultTableService.ColumnDef c : ctx.columns()) {
                    view.put(c.resultField(), masked.get(c.column()));
                }
                preview.add(view);
            }
        }
        int qualityPass = (int) deduped.rows().stream().filter(FieldMappingEngine.Row::valid).count();
        return new TableOutcome(tableKey, false, validCount, invalidCount, duplicateCount,
                rows.size(), deduped.rows().size(), qualityPass, preview, transformMs, writeMs);
    }

    /** 按适配器来源标记分组：无标记（单结果表/旧适配器）归默认表 ""。 */
    public static Map<String, List<Map<String, Object>>> splitByTable(List<Map<String, Object>> rows) {
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        if (rows == null) {
            return grouped;
        }
        for (Map<String, Object> row : rows) {
            Object marker = row == null ? null : row.get(SourceAdapter.RESULT_TABLE_MARKER);
            String key = marker == null ? "" : String.valueOf(marker).trim();
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    /**
     * 确定行集归属的结果表：适配器已标记则直接使用；
     * 未标记（单结果表数据源）时，若字段映射全部归属唯一子表则写入该子表，否则写默认表。
     */
    public static String resolveTableKey(String groupKey, List<DemandApi.Mapping> allMappings) {
        if (StringUtils.hasText(groupKey)) {
            return DemandApi.normalizeTableKey(groupKey);
        }
        Set<String> keys = new LinkedHashSet<>();
        if (allMappings != null) {
            for (DemandApi.Mapping m : allMappings) {
                keys.add(DemandApi.normalizeTableKey(m.tableKey()));
            }
        }
        if (keys.size() == 1) {
            return keys.iterator().next();
        }
        return "";
    }

    /** 移除适配器来源标记（不参与字段映射）；不修改入参行对象。 */
    public static List<Map<String, Object>> stripMarkers(List<Map<String, Object>> rows) {
        List<Map<String, Object>> clean = new ArrayList<>();
        if (rows == null) {
            return clean;
        }
        for (Map<String, Object> r : rows) {
            if (r == null) {
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(r);
            copy.remove(SourceAdapter.RESULT_TABLE_MARKER);
            clean.add(copy);
        }
        return clean;
    }

    /** 去重范围：默认表 demandId，子表 demandId:tableKey。 */
    public static String scopeOf(String demandId, String tableKey) {
        String key = DemandApi.normalizeTableKey(tableKey);
        return key.isEmpty() ? demandId : demandId + ":" + key;
    }
}
