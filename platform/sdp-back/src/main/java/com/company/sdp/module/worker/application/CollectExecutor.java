package com.company.sdp.module.worker.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.integration.datasource.SourceAdapterFactory;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.entity.WatermarkStore;
import com.company.sdp.module.m8schedule.mapper.WatermarkMapper;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.result.application.ResultTableService;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.worker.domain.DedupService;
import com.company.sdp.module.worker.domain.FieldMappingEngine;
import com.company.sdp.module.worker.domain.QualityChecker;
import com.company.sdp.module.webhook.application.WebhookService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 采集执行器：授权校验 → 拉取原始数据 → 字段映射 → 去重 → 质量评分 → 落结果库 → 更新水位线。
 * 任一环节失败向上抛出，由 JobRunService 统一重试与告警。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectExecutor {

    private final DemandApi demandApi;
    private final SourceApi sourceApi;
    private final SourceAdapterFactory adapterFactory;
    private final FieldMappingEngine mappingEngine;
    private final DedupService dedupService;
    private final QualityChecker qualityChecker;
    private final ResultRepository resultRepository;
    private final ResultTableService resultTableService;
    private final WatermarkMapper watermarkMapper;
    private final AlertService alertService;
    private final WebhookService webhookService;
    private final MaskingService maskingService;
    private final ObjectMapper objectMapper;

    @Value("${sdp.worker.max-fetch-rows:1000}")
    private int maxFetchRows;

    @Value("${sdp.worker.max-drain-rounds:50}")
    private int maxDrainRounds;

    @Value("${sdp.worker.max-drain-seconds:240}")
    private int maxDrainSeconds;

    public ExecResult execute(CollectJob job, String traceId, String batchNo, String execType) {
        DemandApi.Snapshot demand = demandApi.load(job.getDemandId());
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + job.getDemandId());
        }
        // 每次执行前复核数据源登记与启用状态
        SourceApi.AuthCheck check = sourceApi.checkAuthorization(demand.sourceId());
        if (!check.registered() || !check.enabled()) {
            throw BizException.forbidden("数据源不可用：" + check.message());
        }
        // FR-08 Robots 遵从：校验结果为「禁止」时拒绝执行；未校验不阻断（由人工在数据源页发起校验）
        SourceApi.RobotsCheck robots = sourceApi.robots(demand.sourceId());
        if (robots.forbidden()) {
            throw BizException.forbidden("数据源 Robots 校验未通过，禁止采集：" + robots.detail());
        }
        if ("未校验".equals(robots.result())) {
            log.warn("数据源 {} 尚未完成 Robots 校验，建议在数据源管理页执行校验", demand.sourceId());
        }

        Map<String, Object> fetchConfig = buildFetchConfig(demand, job, traceId, batchNo);
        // 水位线增量：按 (jobId, tableKey) 读取上次成功批次水位，透传适配器只拉取增量
        List<WatermarkStore> watermarks = watermarkMapper.selectList(new LambdaQueryWrapper<WatermarkStore>()
                .eq(WatermarkStore::getJobId, job.getJobId())
                .orderByAsc(WatermarkStore::getTableKey));
        Map<String, String> watermarkMap = new LinkedHashMap<>();
        for (WatermarkStore w : watermarks) {
            if (StringUtils.hasText(w.getWatermark())) {
                watermarkMap.put(w.getTableKey() == null ? "" : w.getTableKey(), w.getWatermark());
            }
        }

        SourceAdapter adapter = adapterFactory.get(demand.sourceType());
        LocalDateTime now = LocalDateTime.now();
        int maxRounds = Math.max(1, maxDrainRounds);
        int fetchMs = 0;
        int transformMs = 0;
        int writeMs = 0;
        int qualityMs = 0;
        int totalRows = 0;
        int validCount = 0;
        int duplicateCount = 0;
        int invalidCount = 0;
        int qualityTotal = 0;
        int qualityPass = 0;
        String primaryWatermark = null;
        List<Map<String, Object>> preview = new ArrayList<>();
        List<DemandApi.Mapping> allMappings = null;
        Map<String, String> watermarkFields = Map.of();
        String defaultWatermarkField = null;
        Map<String, TableContext> tableCache = new LinkedHashMap<>();
        long drainStart = 0;

        // 一次执行内多轮排空：首轮触发一次采集（若有触发），后续轮次只按推进后的水位读取本次采集结果，
        // 直到取完或达到单次执行上限（轮数 / 时长），避免一次采集几万行时积压无限增长。
        for (int round = 1; round <= maxRounds; round++) {
            if (round > 1) {
                if (maxDrainSeconds > 0 && drainStart > 0
                        && System.currentTimeMillis() - drainStart >= maxDrainSeconds * 1000L) {
                    log.info("任务 {} 单次执行排空达到时长上限 {}s（每轮最多 {} 行），剩余数据留待下次执行",
                            job.getJobId(), maxDrainSeconds, maxFetchRows);
                    break;
                }
                fetchConfig.put(SourceAdapter.SKIP_TRIGGER, true);
            }
            applyWatermarks(fetchConfig, watermarkMap);
            long fetchStart = System.currentTimeMillis();
            List<Map<String, Object>> rawAll = adapter.fetch(fetchConfig, maxFetchRows);
            fetchMs += (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - fetchStart);
            if (round == 1) {
                drainStart = System.currentTimeMillis();
            }
            if (rawAll.isEmpty()) {
                if (round == 1) {
                    boolean firstBatch = watermarkMap.isEmpty();
                    if (firstBatch) {
                        // 首次批次就 0 行通常意味着 SQL 条件/表名/时间范围配置有误，需要人工介入
                        log.warn("任务 {} 首次批次未取到数据，请检查采集 SQL 与时间范围", job.getJobId());
                        alertService.raiseEmptyBatch(job.getJobId(), job.getDemandId(),
                                "任务《" + job.getJobName() + "》首次执行未取到数据，请检查采集 SQL 条件、表名与时间范围");
                    } else {
                        log.info("任务 {} 本批次无新增数据（水位线 {}）", job.getJobId(), watermarkMap);
                    }
                }
                break;
            }
            if (allMappings == null) {
                allMappings = demandApi.mappings(demand.demandId(), demand.version());
                if (allMappings.isEmpty()) {
                    throw BizException.conflict("需求未配置字段映射：" + demand.demandId());
                }
                watermarkFields = toStringMap(fetchConfig.get("tableWatermarkFields"));
                defaultWatermarkField = str(fetchConfig.get("watermarkField"));
            }
            int roundRows = rawAll.size();
            Map<String, String> beforeWatermarks = new LinkedHashMap<>(watermarkMap);

            for (Map.Entry<String, List<Map<String, Object>>> entry : splitByTable(rawAll).entrySet()) {
                String groupKey = entry.getKey();
                // 适配器来源标记不参与字段映射
                List<Map<String, Object>> cleanRows = new ArrayList<>(entry.getValue().size());
                for (Map<String, Object> r : entry.getValue()) {
                    Map<String, Object> copy = new LinkedHashMap<>(r);
                    copy.remove(SourceAdapter.RESULT_TABLE_MARKER);
                    cleanRows.add(copy);
                }
                String tableKey = resolveTableKey(groupKey, allMappings);
                List<DemandApi.Mapping> mappings = DemandApi.forTable(allMappings, tableKey);
                if (mappings.isEmpty()) {
                    String configured = allMappings.stream()
                            .map(m -> DemandApi.normalizeTableKey(m.tableKey()))
                            .filter(k -> !k.isEmpty())
                            .distinct()
                            .reduce((a, b) -> a + "、" + b)
                            .orElse("");
                    throw BizException.conflict("结果表未配置字段映射：" + (tableKey.isEmpty() ? "默认表" : tableKey)
                            + (configured.isEmpty() ? "" : "（需求已配置的结果表 key：" + configured + "，需与数据源结果表名一致）"));
                }
                String watermarkField = watermarkFields.get(tableKey);
                if (!StringUtils.hasText(watermarkField)) {
                    watermarkField = watermarkFields.get(groupKey);
                }
                if (!StringUtils.hasText(watermarkField)) {
                    watermarkField = defaultWatermarkField;
                }
                // 水位线取原始行的最大值：水位字段往往不在结果字段映射中
                String watermark = resolveWatermark(watermarkField, cleanRows);
                if (watermark != null && (primaryWatermark == null || compareWatermark(watermark, primaryWatermark) > 0)) {
                    primaryWatermark = watermark;
                }
                long transformStart = System.currentTimeMillis();
                FieldMappingEngine.TransformResult transformed = mappingEngine.transform(mappings, cleanRows);
                // 去重范围按结果表隔离：默认表 demandId，子表 demandId:tableKey
                String scope = tableKey.isEmpty() ? demand.demandId() : demand.demandId() + ":" + tableKey;
                DedupService.DedupResult deduped = dedupService.filter(scope, transformed);
                transformMs += (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - transformStart);
                validCount += transformed.validCount();
                invalidCount += transformed.invalidCount();
                duplicateCount += deduped.duplicateCount();
                if (deduped.rows().isEmpty()) {
                    // 全部为重复数据：不写结果，只推进水位线，避免下次重复全量拉取
                    log.info("任务 {} 结果表 {} 第 {} 轮 {} 行均为重复数据，跳过后继处理",
                            job.getJobId(), tableKey.isEmpty() ? "默认" : tableKey, round, transformed.total());
                    if (watermark != null) {
                        String effective = saveWatermark(job, demand.demandId(), tableKey, watermark, batchNo);
                        watermarkMap.put(DemandApi.normalizeTableKey(tableKey), effective);
                    }
                    continue;
                }
                // 需求 ↔ 采集结果表 1:N：按结果表分别建表/补列，同一执行内缓存表上下文避免每轮重复检查
                TableContext ctx = tableCache.get(tableKey);
                if (ctx == null) {
                    String displayName = ResultTableService.displayNameOf(
                            demand.resultTableName(), demand.demandName(), tableKey);
                    ResultTableMeta meta = resultTableService.ensureTable(demand.demandId(), tableKey,
                            tableKey.isEmpty() ? null : tableKey, displayName, mappings);
                    List<ResultTableService.ColumnDef> columns = resultTableService.columnsOfMeta(meta);
                    List<String> columnNames = columns.stream().map(ResultTableService.ColumnDef::column).toList();
                    ctx = new TableContext(meta, columns, columnNames);
                    tableCache.put(tableKey, ctx);
                }
                List<Map<String, Object>> rows = new ArrayList<>(deduped.rows().size());
                for (FieldMappingEngine.Row row : deduped.rows()) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("job_id", job.getJobId());
                    r.put("batch_no", batchNo);
                    r.put("trace_id", traceId);
                    r.put("watermark", watermark);
                    r.put("collect_time", now);
                    r.put("data_md5", dedupService.canonicalMd5(row.data()));
                    r.put("row_status", row.valid() ? "正常" : "异常");
                    for (ResultTableService.ColumnDef c : ctx.columns()) {
                        Object v = row.data().get(c.resultField());
                        // 机密级字段入库前加密（不落明文）；去重与质量评分仍按明文口径计算
                        r.put(c.column(), v == null ? null
                                : maskingService.encryptIfSecret(c.resultField(), String.valueOf(v)));
                    }
                    rows.add(r);
                }
                long writeStart = System.currentTimeMillis();
                resultRepository.insertResults(ctx.meta().getTableName(), ctx.columnNames(), rows);
                writeMs += (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - writeStart);
                // 落结果库成功后再登记去重 MD5：写库失败重试不会被判重跳过而丢数据
                dedupService.register(scope, deduped.rows());
                resultTableService.touch(ctx.meta(), batchNo, now, rows.size());
                totalRows += rows.size();
                qualityTotal += deduped.rows().size();
                qualityPass += (int) deduped.rows().stream().filter(FieldMappingEngine.Row::valid).count();
                if (watermark != null) {
                    String effective = saveWatermark(job, demand.demandId(), tableKey, watermark, batchNo);
                    watermarkMap.put(DemandApi.normalizeTableKey(tableKey), effective);
                }
                for (FieldMappingEngine.Row row : deduped.rows()) {
                    if (preview.size() >= 5) {
                        break;
                    }
                    preview.add(maskingService.maskData(row.data()));
                }
            }

            if (roundRows < maxFetchRows) {
                break;
            }
            if (round >= maxRounds) {
                log.info("任务 {} 单次执行排空达到轮次上限 {} 轮（每轮最多 {} 行），剩余数据留待下次执行",
                        job.getJobId(), maxRounds, maxFetchRows);
                break;
            }
            if (sameWatermarks(beforeWatermarks, watermarkMap)) {
                log.warn("任务 {} 第 {} 轮水位未推进（可能缺少水位字段或水位未更新），停止继续拉取以避免重复处理",
                        job.getJobId(), round);
                break;
            }
        }

        if (totalRows == 0) {
            return new ExecResult(0, validCount, duplicateCount, invalidCount,
                    BigDecimal.valueOf(100), true, primaryWatermark, List.of(),
                    fetchMs, transformMs, writeMs, 0);
        }
        // 质量评分按本次执行全部轮次去重后的落库行累计口径计算，与落库行保持一致
        long qualityStart = System.currentTimeMillis();
        QualityChecker.QualityOutcome quality = qualityChecker.evaluateCounts(qualityTotal, qualityPass);
        resultRepository.insertQualityResult(demand.demandId(), job.getJobId(), batchNo,
                quality.total(), quality.pass(), quality.fail(), quality.score(), quality.passed());
        qualityMs += (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - qualityStart);
        if (!quality.passed()) {
            log.warn("任务 {} 质量评分未达标 score={} jobId={}", batchNo, quality.score(), job.getJobId());
        }
        try {
            webhookService.publishResultReady(demand.demandId(), demand.demandName(), job.getJobId(), job.getJobName(),
                    batchNo, traceId, totalRows, validCount, duplicateCount, invalidCount,
                    quality.score(), quality.passed(), now);
        } catch (Exception e) {
            log.warn("Webhook result.ready 发布失败 jobId={} batchNo={}: {}", job.getJobId(), batchNo, e.getMessage());
        }
        return new ExecResult(totalRows, validCount, duplicateCount, invalidCount,
                quality.score(), quality.passed(), primaryWatermark, preview,
                fetchMs, transformMs, writeMs, qualityMs);
    }

    /** 将最新水位同步到适配器配置：watermarks 按结果表键，watermarkValue 兼容单表 / DB 适配器。 */
    private void applyWatermarks(Map<String, Object> fetchConfig, Map<String, String> watermarkMap) {
        if (!watermarkMap.isEmpty()) {
            fetchConfig.put("watermarks", new LinkedHashMap<>(watermarkMap));
        }
        String primary = watermarkMap.get("");
        if (!StringUtils.hasText(primary) && watermarkMap.size() == 1) {
            primary = watermarkMap.values().iterator().next();
        }
        if (StringUtils.hasText(primary)) {
            fetchConfig.put("watermarkValue", primary);
        }
    }

    private boolean sameWatermarks(Map<String, String> before, Map<String, String> after) {
        if (before.size() != after.size()) {
            return false;
        }
        for (Map.Entry<String, String> e : before.entrySet()) {
            if (!Objects.equals(e.getValue(), after.get(e.getKey()))) {
                return false;
            }
        }
        return true;
    }

    private record TableContext(ResultTableMeta meta, List<ResultTableService.ColumnDef> columns,
                                List<String> columnNames) {
    }

    /** 按适配器来源标记分组：无标记（单结果表/旧适配器）归默认表 ""。 */
    private Map<String, List<Map<String, Object>>> splitByTable(List<Map<String, Object>> rows) {
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object marker = row.get(SourceAdapter.RESULT_TABLE_MARKER);
            String key = marker == null ? "" : String.valueOf(marker).trim();
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    /**
     * 确定行集归属的结果表：适配器已标记则直接使用；
     * 未标记（单结果表数据源）时，若字段映射全部归属唯一子表则写入该子表，否则写默认表。
     */
    private String resolveTableKey(String groupKey, List<DemandApi.Mapping> allMappings) {
        if (StringUtils.hasText(groupKey)) {
            return DemandApi.normalizeTableKey(groupKey);
        }
        Set<String> keys = new LinkedHashSet<>();
        for (DemandApi.Mapping m : allMappings) {
            keys.add(DemandApi.normalizeTableKey(m.tableKey()));
        }
        if (keys.size() == 1) {
            return keys.iterator().next();
        }
        return "";
    }

    private Map<String, String> toStringMap(Object raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    out.put(String.valueOf(k), String.valueOf(v));
                }
            });
        }
        return out;
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private Map<String, Object> buildFetchConfig(DemandApi.Snapshot demand, CollectJob job, String traceId,
                                                 String batchNo) {
        Map<String, Object> base = new LinkedHashMap<>(sourceApi.loadConnConfig(demand.sourceId()));
        if (StringUtils.hasText(demand.sourceConfig())) {
            try {
                Map<String, Object> override = objectMapper.readValue(demand.sourceConfig(),
                        new TypeReference<LinkedHashMap<String, Object>>() {
                        });
                base.putAll(override);
            } catch (Exception e) {
                log.warn("需求采集参数解析失败 demandId={}", demand.demandId(), e);
            }
        }
        // 平台上下文在需求配置之后注入，防止配置伪造：脚本适配器（AI_SCRIPT）按此组参并落沙箱台账
        base.put("__sdp_demandId", demand.demandId());
        base.put("__sdp_jobId", job.getJobId());
        base.put("__sdp_batchNo", batchNo);
        base.put("__sdp_traceId", traceId);
        return base;
    }

    static String resolveWatermark(String watermarkField, List<Map<String, Object>> rows) {
        if (!StringUtils.hasText(watermarkField) || rows.isEmpty()) {
            return null;
        }
        String key = watermarkField.trim();
        String max = null;
        for (Map<String, Object> row : rows) {
            Object v = row.get(key);
            if (v == null) {
                continue;
            }
            // JDBC 时间标准化为 ISO（含 T），数据库比较统一用空格分隔格式
            String s = String.valueOf(v).replace('T', ' ');
            if (max == null || compareWatermark(s, max) > 0) {
                max = s;
            }
        }
        return max;
    }

    /**
     * 水位比较：纯数字水位按数值比较（避免 bigint 型 id 按字典序 "9" > "711" 取错最大值），
     * 其余（日期时间等定长格式字符串）按字典序比较。
     */
    static int compareWatermark(String a, String b) {
        if (a == null) {
            return b == null ? 0 : -1;
        }
        if (b == null) {
            return 1;
        }
        BigDecimal na = parseNumber(a);
        BigDecimal nb = parseNumber(b);
        if (na != null && nb != null) {
            return na.compareTo(nb);
        }
        return a.compareTo(b);
    }

    static BigDecimal parseNumber(String s) {
        String t = s.trim();
        if (t.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 水位按 (jobId, tableKey) 独立保存：默认表 wmKey=jobId，子表 wmKey=jobId::tableKey。返回最终生效水位。 */
    private String saveWatermark(CollectJob job, String demandId, String tableKey, String watermark, String batchNo) {
        String key = DemandApi.normalizeTableKey(tableKey);
        String wmKey = key.isEmpty() ? job.getJobId() : job.getJobId() + "::" + key;
        WatermarkStore existing = watermarkMapper.selectById(wmKey);
        if (existing == null) {
            WatermarkStore w = new WatermarkStore();
            w.setWmKey(wmKey);
            w.setJobId(job.getJobId());
            w.setDemandId(demandId);
            w.setTableKey(key);
            w.setWatermark(watermark);
            w.setWatermarkType("STRING");
            w.setBatchNo(batchNo);
            w.setUpdateTime(LocalDateTime.now());
            watermarkMapper.insert(w);
            return watermark;
        } else {
            String previous = existing.getWatermark();
            if (StringUtils.hasText(previous) && compareWatermark(watermark, previous) < 0) {
                // 水位只进不退：避免重复拉到的旧数据把水位拉回
                log.warn("任务 {} 结果表 {} 新水位 {} 小于已有水位 {}，保留已有水位",
                        job.getJobId(), key.isEmpty() ? "默认" : key, watermark, previous);
                return previous;
            }
            existing.setJobId(job.getJobId());
            existing.setDemandId(demandId);
            existing.setTableKey(key);
            existing.setWatermark(watermark);
            existing.setBatchNo(batchNo);
            existing.setUpdateTime(LocalDateTime.now());
            watermarkMapper.updateById(existing);
            return watermark;
        }
    }

    private String writeJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("结果序列化失败", e);
        }
    }

    public record ExecResult(int rowCount, int validCount, int duplicateCount, int invalidCount,
                             BigDecimal qualityScore, boolean qualityPassed, String watermark,
                             List<Map<String, Object>> preview,
                             int fetchMs, int transformMs, int writeMs, int qualityMs) {
    }
}
