package com.company.sdp.module.worker.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.integration.datasource.ParamTemplateResolver;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.integration.datasource.SourceAdapterFactory;
import com.company.sdp.integration.datasource.SourceRateLimiter;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.entity.WatermarkStore;
import com.company.sdp.module.m8schedule.mapper.WatermarkMapper;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.result.application.IngestPipeline;
import com.company.sdp.module.result.application.IngestService;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.worker.domain.QualityChecker;
import com.company.sdp.module.webhook.application.WebhookService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 采集执行器：授权校验 → 拉取原始数据 → 字段映射 → 去重 → 质量评分 → 落结果库 → 更新水位线。
 * 入库环节（映射/去重/建表/加密/分片写入/预览）统一委托 IngestService → IngestPipeline（结果受控入库唯一链）。
 * 任一环节失败向上抛出，由 JobRunService 统一重试与告警。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectExecutor {

    private final DemandApi demandApi;
    private final SourceApi sourceApi;
    private final SourceAdapterFactory adapterFactory;
    private final IngestService ingestService;
    private final QualityChecker qualityChecker;
    private final ResultRepository resultRepository;
    private final WatermarkMapper watermarkMapper;
    private final AlertService alertService;
    private final WebhookService webhookService;
    private final ObjectMapper objectMapper;

    @Value("${sdp.worker.max-fetch-rows:1000}")
    private int maxFetchRows;

    @Value("${sdp.worker.max-drain-rounds:50}")
    private int maxDrainRounds;

    @Value("${sdp.worker.max-drain-seconds:240}")
    private int maxDrainSeconds;

    /** 迭代五 M4.5：参数变量/模板解析（纯组件，无状态） */
    @Autowired
    private ParamTemplateResolver templateResolver = new ParamTemplateResolver();

    /** 迭代五 M4.5：同源执行限流（测试构造时可空） */
    @Autowired(required = false)
    private SourceRateLimiter sourceRateLimiter;

    public ExecResult execute(CollectJob job, String traceId, String batchNo, String execType) {
        DemandApi.Snapshot demand = demandApi.load(job.getDemandId());
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + job.getDemandId());
        }
        // 多源：优先按任务绑定执行，无绑定回退需求快照（兼容单源/存量任务/单测）
        DemandApi.Binding binding = resolveBinding(demand, job);
        if (!binding.enabled()) {
            throw BizException.forbidden("数据源绑定已停用：" + binding.sourceKey());
        }
        String sourceId = StringUtils.hasText(binding.sourceId()) ? binding.sourceId() : demand.sourceId();
        String sourceKey = StringUtils.hasText(binding.sourceKey()) ? binding.sourceKey() : "default";
        boolean defaultSource = binding.defaultSource();
        // 每次执行前复核数据源登记与启用状态
        SourceApi.AuthCheck check = sourceApi.checkAuthorization(sourceId);
        if (!check.registered() || !check.enabled()) {
            throw BizException.forbidden("数据源不可用：" + check.message());
        }
        String sourceType = StringUtils.hasText(check.sourceType()) ? check.sourceType() : demand.sourceType();
        // FR-08 Robots 遵从：校验结果为「禁止」时拒绝执行；未校验不阻断（由人工在数据源页发起校验）
        SourceApi.RobotsCheck robots = sourceApi.robots(sourceId);
        if (robots.forbidden()) {
            throw BizException.forbidden("数据源 Robots 校验未通过，禁止采集：" + robots.detail());
        }
        if ("未校验".equals(robots.result())) {
            log.warn("数据源 {} 尚未完成 Robots 校验，建议在数据源管理页执行校验", sourceId);
        }

        Map<String, Object> bindingConfigMap = parseConfigMap(binding.sourceConfig());
        Map<String, Object> rawBaseConfig = buildRawConfig(sourceId, demand, binding, bindingConfigMap);
        Map<String, String> businessVars = resolveBusinessVars(sourceId, bindingConfigMap);
        String lastSuccessTime = latestSuccessTime(job.getJobId());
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

        SourceAdapter adapter = adapterFactory.get(sourceType);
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
        Map<String, IngestPipeline.TableContext> tableCache = new LinkedHashMap<>();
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
            }
            // 每轮基于未解析的原始配置重新做模板解析：注入最新水位/批次/时间等系统变量
            Map<String, Object> fetchConfig = buildRoundFetchConfig(sourceType, rawBaseConfig, businessVars,
                    watermarkMap, job, demand, traceId, batchNo, round, lastSuccessTime);
            if (round > 1) {
                fetchConfig.put(SourceAdapter.SKIP_TRIGGER, true);
            }
            // 每轮拉取前清除上一轮适配器写入的产物元信息，防止跨轮误用
            fetchConfig.remove(SourceAdapter.RESULT_META);
            applyWatermarks(fetchConfig, watermarkMap);
            if (sourceRateLimiter != null) {
                try {
                    SourceApi.RateLimitInfo rate = sourceApi.rateLimit(sourceId);
                    if (rate != null && (rate.rateLimit() > 0 || rate.minInterval() > 0)) {
                        sourceRateLimiter.acquire(sourceId, rate.rateLimit(), rate.minInterval());
                    }
                } catch (Exception e) {
                    log.warn("数据源限流等待失败（忽略并继续）sourceId={}: {}", sourceId, e.getMessage());
                }
            }
            long fetchStart = System.currentTimeMillis();
            List<Map<String, Object>> rawAll = adapter.fetch(fetchConfig, maxFetchRows);
            fetchMs += (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - fetchStart);
            IngestService.ArtifactMeta artifactMeta = artifactMetaOf(fetchConfig);
            if (round == 1) {
                drainStart = System.currentTimeMillis();
            }
            if (rawAll.isEmpty()) {
                if (round == 1) {
                    boolean firstBatch = watermarkMap.isEmpty();
                    if (firstBatch) {
                        // 首次批次就 0 行通常意味着 SQL 条件/表名/时间范围配置有误，需要人工介入
                        log.warn("任务 {} 首次批次未取到数据，请检查采集 SQL 与时间范围", job.getJobId());
                        String suffix = defaultSource ? "" : "（数据源：" + sourceKey + "）";
                        alertService.raiseEmptyBatch(job.getJobId(), job.getDemandId(),
                                "任务《" + job.getJobName() + "》首次执行未取到数据" + suffix + "，请检查采集 SQL 条件、表名与时间范围");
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

            for (Map.Entry<String, List<Map<String, Object>>> entry : IngestPipeline.splitByTable(rawAll).entrySet()) {
                String groupKey = entry.getKey();
                // 适配器来源标记不参与字段映射（入库流水线内部同样会移除，此处先移除用于水位计算）
                List<Map<String, Object>> cleanRows = IngestPipeline.stripMarkers(entry.getValue());
                // 映射按原始 tableKey 匹配；落库/水位/去重按源隔离后的有效 tableKey
                String baseTableKey = IngestPipeline.resolveTableKey(groupKey, allMappings);
                String tableKey = effectiveTableKey(sourceKey, baseTableKey, defaultSource);
                List<DemandApi.Mapping> mappings = DemandApi.forTable(allMappings, baseTableKey);
                if (mappings.isEmpty()) {
                    String configured = allMappings.stream()
                            .map(m -> DemandApi.normalizeTableKey(m.tableKey()))
                            .filter(k -> !k.isEmpty())
                            .distinct()
                            .reduce((a, b) -> a + "、" + b)
                            .orElse("");
                    throw BizException.conflict("结果表未配置字段映射：" + (baseTableKey.isEmpty() ? "默认表" : baseTableKey)
                            + (configured.isEmpty() ? "" : "（需求已配置的结果表 key：" + configured + "，需与数据源结果表名一致）"));
                }
                String watermarkField = watermarkFields.get(baseTableKey);
                if (!StringUtils.hasText(watermarkField)) {
                    watermarkField = watermarkFields.get(groupKey);
                }
                if (!StringUtils.hasText(watermarkField)) {
                    watermarkField = watermarkFields.get(tableKey);
                }
                if (!StringUtils.hasText(watermarkField)) {
                    watermarkField = defaultWatermarkField;
                }
                // 水位线取原始行的最大值：水位字段往往不在结果字段映射中
                String watermark = resolveWatermark(watermarkField, cleanRows);
                if (watermark != null && (primaryWatermark == null || compareWatermark(watermark, primaryWatermark) > 0)) {
                    primaryWatermark = watermark;
                }
                IngestPipeline.TableOutcome outcome = ingestService.ingestTable(
                        new IngestService.TableIngestCommand(demand.demandId(), demand.demandName(),
                                demand.resultTableName(), tableKey, mappings, cleanRows,
                                job.getJobId(), batchNo, traceId, watermark, now,
                                execType, sourceType, artifactMeta),
                        tableCache, Math.max(0, 5 - preview.size()));
                transformMs += outcome.transformMs();
                writeMs += outcome.writeMs();
                validCount += outcome.validCount();
                invalidCount += outcome.invalidCount();
                duplicateCount += outcome.duplicateCount();
                if (outcome.skippedAllDuplicate()) {
                    // 全部为重复数据：不写结果，只推进水位线，避免下次重复全量拉取
                    log.info("任务 {} 结果表 {} 第 {} 轮 {} 行均为重复数据，跳过后继处理",
                            job.getJobId(), tableKey.isEmpty() ? "默认" : tableKey, round, entry.getValue().size());
                    if (watermark != null) {
                        String effective = saveWatermark(job, demand.demandId(), tableKey, watermark, batchNo);
                        watermarkMap.put(DemandApi.normalizeTableKey(tableKey), effective);
                    }
                    continue;
                }
                totalRows += outcome.writtenRows();
                qualityTotal += outcome.qualityTotal();
                qualityPass += outcome.qualityPass();
                if (watermark != null) {
                    String effective = saveWatermark(job, demand.demandId(), tableKey, watermark, batchNo);
                    watermarkMap.put(DemandApi.normalizeTableKey(tableKey), effective);
                }
                for (Map<String, Object> p : outcome.preview()) {
                    if (preview.size() >= 5) {
                        break;
                    }
                    preview.add(p);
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

    /** 读取适配器在本次 fetch 中写入的产物元信息（沙箱/文件产物引用）；无产物返回 null。 */
    private IngestService.ArtifactMeta artifactMetaOf(Map<String, Object> fetchConfig) {
        Object raw = fetchConfig.get(SourceAdapter.RESULT_META);
        if (!(raw instanceof Map<?, ?> meta) || meta.isEmpty()) {
            return null;
        }
        Object sha = meta.get("sha256");
        if (sha == null || String.valueOf(sha).isBlank()) {
            return null;
        }
        Object bytes = meta.get("bytes");
        Long bytesValue = null;
        if (bytes instanceof Number n) {
            bytesValue = n.longValue();
        } else if (bytes != null) {
            try {
                bytesValue = Long.parseLong(String.valueOf(bytes).trim());
            } catch (NumberFormatException ignored) {
                bytesValue = null;
            }
        }
        Object expiresAt = meta.get("expiresAt");
        return new IngestService.ArtifactMeta(String.valueOf(sha).trim(), bytesValue,
                expiresAt == null ? null : String.valueOf(expiresAt));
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

    /** 解析任务的数据源绑定：任务绑定ID → 同需求按 sourceKey 匹配 → 默认绑定 → 需求快照（单源兼容）。 */
    private DemandApi.Binding resolveBinding(DemandApi.Snapshot demand, CollectJob job) {
        DemandApi.Binding binding = null;
        if (StringUtils.hasText(job.getDemandSourceId())) {
            try {
                binding = demandApi.binding(job.getDemandSourceId());
            } catch (Exception e) {
                log.warn("读取任务数据源绑定失败 jobId={}: {}", job.getJobId(), e.getMessage());
            }
        }
        if (binding == null) {
            try {
                List<DemandApi.Binding> list = demandApi.bindings(demand.demandId());
                if (list != null && !list.isEmpty()) {
                    String wantedKey = job.getSourceKey();
                    binding = list.stream()
                            .filter(DemandApi.Binding::enabled)
                            .filter(b -> StringUtils.hasText(wantedKey) ? wantedKey.equals(b.sourceKey()) : b.defaultSource())
                            .findFirst()
                            .orElse(null);
                    if (binding == null) {
                        binding = list.stream().filter(DemandApi.Binding::defaultSource).findFirst().orElse(list.get(0));
                    }
                }
            } catch (Exception e) {
                log.warn("读取需求数据源绑定列表失败 demandId={}: {}", demand.demandId(), e.getMessage());
            }
        }
        if (binding == null) {
            binding = new DemandApi.Binding(null, demand.demandId(), demand.sourceId(),
                    StringUtils.hasText(job.getSourceKey()) ? job.getSourceKey() : "default",
                    demand.sourceConfig(), 1, "启用");
        }
        return binding;
    }

    /**
     * 构建未解析的原始采集配置：
     * 默认绑定/存量任务保持旧行为（loadConnConfig + 需求采集参数覆盖）；
     * 其余绑定走四层合并（connection < credential 展开 < defaultConfig < 绑定覆盖）。
     */
    private Map<String, Object> buildRawConfig(String sourceId, DemandApi.Snapshot demand,
                                               DemandApi.Binding binding, Map<String, Object> bindingConfigMap) {
        if (binding.defaultSource()) {
            Map<String, Object> conn = sourceApi.loadConnConfig(sourceId);
            Map<String, Object> base = conn == null ? new LinkedHashMap<>() : new LinkedHashMap<>(conn);
            String cfg = StringUtils.hasText(binding.sourceConfig()) ? binding.sourceConfig() : demand.sourceConfig();
            if (StringUtils.hasText(cfg)) {
                try {
                    Map<String, Object> override = objectMapper.readValue(cfg,
                            new TypeReference<LinkedHashMap<String, Object>>() {
                            });
                    base.putAll(override);
                } catch (Exception e) {
                    log.warn("需求采集参数解析失败 demandId={}", demand.demandId(), e);
                }
            }
            return base;
        }
        return new LinkedHashMap<>(sourceApi.resolveRuntimeConfig(sourceId,
                new LinkedHashMap<>(bindingConfigMap == null ? Map.of() : bindingConfigMap)));
    }

    private Map<String, Object> parseConfigMap(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> m = objectMapper.readValue(json,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
            return m == null ? new LinkedHashMap<>() : new LinkedHashMap<>(m);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private Map<String, String> resolveBusinessVars(String sourceId, Map<String, Object> bindingConfigMap) {
        try {
            Map<String, String> vars = sourceApi.resolveVariables(sourceId, bindingConfigMap);
            return vars == null ? new LinkedHashMap<>() : new LinkedHashMap<>(vars);
        } catch (Exception e) {
            throw new IllegalStateException("数据源变量解析失败：" + e.getMessage(), e);
        }
    }

    private String latestSuccessTime(String jobId) {
        try {
            Map<String, Object> latest = resultRepository.latestSuccessfulLog(jobId);
            if (latest == null || latest.get("start_time") == null) {
                return null;
            }
            Object st = latest.get("start_time");
            return String.valueOf(st).replace('T', ' ');
        } catch (Exception e) {
            return null;
        }
    }

    /** 每轮拉取前基于原始配置副本做变量/模板解析并注入平台上下文（防伪造）。 */
    private Map<String, Object> buildRoundFetchConfig(String sourceType, Map<String, Object> rawBaseConfig,
                                                      Map<String, String> businessVars, Map<String, String> watermarkMap,
                                                      CollectJob job, DemandApi.Snapshot demand, String traceId,
                                                      String batchNo, int round, String lastSuccessTime) {
        String wm = watermarkMap.get("");
        if (!StringUtils.hasText(wm) && watermarkMap.size() == 1) {
            wm = watermarkMap.values().iterator().next();
        }
        Map<String, String> systemVars = templateResolver.systemVars(wm, lastSuccessTime, batchNo,
                maxFetchRows, round, null);
        Map<String, Object> fetchConfig = templateResolver.resolveConfig(sourceType, rawBaseConfig,
                businessVars, systemVars);
        // 平台上下文在模板解析之后注入，防止配置/变量伪造：脚本适配器（AI_SCRIPT）按此组参并落沙箱台账
        fetchConfig.put("__sdp_demandId", demand.demandId());
        fetchConfig.put("__sdp_jobId", job.getJobId());
        fetchConfig.put("__sdp_batchNo", batchNo);
        fetchConfig.put("__sdp_traceId", traceId);
        return fetchConfig;
    }

    /** 有效结果表键：默认绑定沿用原 tableKey；其余按 sourceKey 隔离，并校验合法性/长度（≤40）。 */
    private String effectiveTableKey(String sourceKey, String baseTableKey, boolean defaultSource) {
        if (defaultSource) {
            return DemandApi.normalizeTableKey(baseTableKey);
        }
        String key = DemandApi.effectiveTableKey(sourceKey, baseTableKey);
        if (key.length() > 40 || !key.matches("[A-Za-z0-9_]+")) {
            throw BizException.conflict("多源结果表标识不合法或超长（≤40）：" + key);
        }
        return key;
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
