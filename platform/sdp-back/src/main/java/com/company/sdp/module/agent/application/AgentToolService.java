package com.company.sdp.module.agent.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.integration.datasource.ParamTemplateResolver;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.integration.datasource.SourceAdapterFactory;
import com.company.sdp.integration.datasource.impl.DataServiceSourceAdapter;
import com.company.sdp.integration.datasource.impl.DbSourceAdapter;
import com.company.sdp.module.agent.dto.AiToolRequests;
import com.company.sdp.module.agent.entity.AgentTrace;
import com.company.sdp.module.agent.mapper.AgentTraceMapper;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.governance.application.GovernanceService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.dto.DemandDTO;
import com.company.sdp.module.m1demand.dto.DemandSourceDTO;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m2source.application.SourceAppService;
import com.company.sdp.module.m2source.application.SourceConfigResolver;
import com.company.sdp.module.m2source.dto.SourceDTO;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m4script.application.ScriptService;
import com.company.sdp.module.m8schedule.application.JobAppService;
import com.company.sdp.module.m8schedule.dto.JobDTO;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.quality.application.QualityService;
import com.company.sdp.module.quality.entity.QualityRule;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迭代三：平台侧 AI 工具服务，供 agent-service 经 /api/v1/ai-tools/** 受控调用。
 * 约束：Agent 不直连业务库；写操作遵循"生成即草稿 + 高危工具层确认 + 幂等 + 审计"。
 */
@Slf4j
@Service
public class AgentToolService {

    /** 字段映射允许的数据类型，与 V1 field_mapping 注释口径一致 */
    private static final Set<String> ALLOWED_DATA_TYPES = Set.of("字符串", "整型", "浮点", "日期", "布尔");
    /** AI 创建需求字段清单上限 */
    private static final int MAX_CREATE_DEMAND_FIELDS = 150;
    private static final Set<String> ALLOWED_LANGUAGES = Set.of("python", "javascript");
    private static final Set<String> SECRET_CONFIG_KEYS = Set.of("password", "token", "secret", "accessKey",
            "accessSecret", "apiKey", "appSecret", "privateKey");
    private static final String STATUS_DRAFT = "草稿";
    private static final String STATUS_PENDING_APPROVAL = "待审批";
    private static final int SAMPLE_ROW_LIMIT = 5;
    private static final int SAMPLE_FIELD_LIMIT = 100;
    private static final int SAMPLE_VALUE_MAX_LEN = 60;

    private final DemandApi demandApi;
    private final DemandAppService demandAppService;
    private final SourceAppService sourceAppService;
    private final SourceConfigResolver sourceConfigResolver;
    private final JobAppService jobAppService;
    private final AgentTraceMapper traceMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate bizJdbc;
    private final JdbcTemplate resultJdbc;
    private final MaskingService maskingService;
    private final DbSourceAdapter dbSourceAdapter;
    private final DataServiceSourceAdapter dataServiceSourceAdapter;
    private final ScriptService scriptService;
    private final SourceAdapterFactory adapterFactory;
    private final GovernanceService governanceService;
    private final QualityService qualityService;
    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    private final long dailyTokenLimit;

    /** Redis 不可用时的本地配额降级计数（单实例生效） */
    private final Map<String, Long> localQuota = new ConcurrentHashMap<>();

    /** 迭代五 M4.5：参数变量/模板解析（纯组件，无状态） */
    @Autowired
    private ParamTemplateResolver templateResolver = new ParamTemplateResolver();

    public AgentToolService(DemandApi demandApi, DemandAppService demandAppService,
                           SourceAppService sourceAppService, SourceConfigResolver sourceConfigResolver,
                           JobAppService jobAppService,
                           AgentTraceMapper traceMapper,
                           AuditService auditService, ObjectMapper objectMapper,
                           @Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc,
                           @Qualifier("resultJdbcTemplate") JdbcTemplate resultJdbc,
                           MaskingService maskingService, DbSourceAdapter dbSourceAdapter,
                           DataServiceSourceAdapter dataServiceSourceAdapter,
                           ScriptService scriptService,
                           SourceAdapterFactory adapterFactory,
                           GovernanceService governanceService, QualityService qualityService,
                           @Qualifier("stringRedisTemplate") StringRedisTemplate redisTemplate,
                           @Value("${sdp.redis.enabled:true}") boolean redisEnabled,
                           @Value("${sdp.agent-tools.daily-token-limit:200000}") long dailyTokenLimit) {
        this.demandApi = demandApi;
        this.demandAppService = demandAppService;
        this.sourceAppService = sourceAppService;
        this.sourceConfigResolver = sourceConfigResolver;
        this.jobAppService = jobAppService;
        this.traceMapper = traceMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.bizJdbc = bizJdbc;
        this.resultJdbc = resultJdbc;
        this.maskingService = maskingService;
        this.dbSourceAdapter = dbSourceAdapter;
        this.dataServiceSourceAdapter = dataServiceSourceAdapter;
        this.scriptService = scriptService;
        this.adapterFactory = adapterFactory;
        this.governanceService = governanceService;
        this.qualityService = qualityService;
        this.redisTemplate = redisTemplate;
        this.redisEnabled = redisEnabled;
        this.dailyTokenLimit = dailyTokenLimit;
    }

    /** 读取需求快照与字段映射（复用 DemandApi，不暴露数据源凭据）。 */
    public Map<String, Object> loadDemand(String demandId) {
        DemandApi.Snapshot snap = requireDemand(demandId);
        List<DemandApi.Mapping> mappings = demandApi.mappings(snap.demandId(), snap.version());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("demandId", snap.demandId());
        result.put("demandName", snap.demandName());
        result.put("status", snap.status());
        result.put("sourceId", snap.sourceId());
        result.put("sourceType", snap.sourceType());
        result.put("ownerId", snap.ownerId());
        result.put("version", snap.version());
        result.put("resultTableName", snap.resultTableName());
        result.put("sourceConfig", snap.sourceConfig());
        result.put("mappings", mappings);
        // 迭代四：补充流程上下文，供对话式 AI 判断下一步动作
        List<String> missingMappingFields = new ArrayList<>();
        for (DemandApi.Mapping m : mappings) {
            if (!StringUtils.hasText(m.sourceField()) && !StringUtils.hasText(m.defaultValue())) {
                missingMappingFields.add(m.resultField());
            }
        }
        result.put("mappingsComplete", !mappings.isEmpty() && missingMappingFields.isEmpty());
        result.put("missingMappingFields", missingMappingFields);
        result.put("source", sourceSummary(snap.sourceId(), snap.sourceType()));
        result.put("sourceBindings", bindingsOfDemand(snap.demandId()));
        result.put("jobs", jobsOfDemand(snap.demandId()));
        result.put("resultTables", resultTablesOfDemand(snap.demandId()));
        result.put("latestExecution", latestExecutionOf(snap.demandId(), null));
        result.put("latestQuality", latestQualityOf(snap.demandId()));
        return result;
    }

    /** 数据源摘要（不返回明文凭据）。 */
    private Map<String, Object> sourceSummary(String sourceId, String fallbackType) {
        if (!StringUtils.hasText(sourceId)) {
            return null;
        }
        try {
            DataSourceEntity view = sourceAppService.get(sourceId);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sourceId", view.getSourceId());
            m.put("sourceName", view.getSourceName());
            m.put("sourceType", view.getSourceType());
            m.put("status", view.getStatus());
            m.put("healthStatus", view.getHealthStatus());
            m.put("ownerId", view.getOwnerId());
            m.put("connConfig", parseJson(view.getConnConfig()));
            return m;
        } catch (Exception e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sourceId", sourceId);
            m.put("sourceType", fallbackType);
            return m;
        }
    }

    private List<Map<String, Object>> jobsOfDemand(String demandId) {
        try {
            return bizJdbc.queryForList("SELECT job_id AS jobId, job_name AS jobName, cron_expr AS cronExpr, "
                    + "demand_source_id AS demandSourceId, source_key AS sourceKey, "
                    + "job_status AS jobStatus, last_exec_status AS lastExecStatus, last_exec_time AS lastExecTime, "
                    + "exec_type_default AS execTypeDefault FROM collect_job WHERE demand_id = ? AND is_deleted = 0 "
                    + "ORDER BY create_time DESC LIMIT 20", demandId);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 需求数据源绑定摘要（含绑定ID/sourceKey/变量定义与任务数，不返回凭据）。 */
    private List<Map<String, Object>> bindingsOfDemand(String demandId) {
        try {
            return demandAppService.sourceBindings(demandId);
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<Map<String, Object>> resultTablesOfDemand(String demandId) {
        try {
            return bizJdbc.queryForList("SELECT meta_id AS metaId, demand_id AS demandId, table_name AS tableName, "
                    + "table_key AS tableKey, display_name AS displayName, row_count AS rowCount, "
                    + "last_batch AS lastBatch, last_collect_time AS lastCollectTime, status FROM result_table_meta "
                    + "WHERE demand_id = ? ORDER BY update_time DESC LIMIT 20", demandId);
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, Object> latestExecutionOf(String demandId, String jobId) {
        try {
            List<Map<String, Object>> rows;
            if (StringUtils.hasText(jobId)) {
                rows = resultJdbc.queryForList("SELECT log_id AS logId, job_id AS jobId, demand_id AS demandId, "
                        + "demand_source_id AS demandSourceId, source_key AS sourceKey, "
                        + "trace_id AS traceId, batch_no AS batchNo, start_time AS startTime, end_time AS endTime, "
                        + "duration, row_count AS rowCount, exec_status AS execStatus, exec_type AS execType, "
                        + "trigger_type AS triggerType, error_msg AS errorMsg FROM job_exec_log "
                        + "WHERE job_id = ? ORDER BY start_time DESC LIMIT 1", jobId);
            } else {
                rows = resultJdbc.queryForList("SELECT log_id AS logId, job_id AS jobId, demand_id AS demandId, "
                        + "demand_source_id AS demandSourceId, source_key AS sourceKey, "
                        + "trace_id AS traceId, batch_no AS batchNo, start_time AS startTime, end_time AS endTime, "
                        + "duration, row_count AS rowCount, exec_status AS execStatus, exec_type AS execType, "
                        + "trigger_type AS triggerType, error_msg AS errorMsg FROM job_exec_log "
                        + "WHERE demand_id = ? ORDER BY start_time DESC LIMIT 1", demandId);
            }
            return rows.isEmpty() ? null : truncateRow(rows.get(0), "errorMsg", 240);
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> latestQualityOf(String demandId) {
        try {
            List<Map<String, Object>> rows = resultJdbc.queryForList("SELECT demand_id AS demandId, "
                    + "job_id AS jobId, batch_no AS batchNo, total_count AS totalCount, pass_count AS passCount, "
                    + "fail_count AS failCount, score, batch_passed AS batchPassed, check_time AS checkTime "
                    + "FROM quality_result WHERE demand_id = ? ORDER BY check_time DESC LIMIT 1", demandId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 读取数据源与脱敏后的连接配置，并按数据源类型拉取样例字段（P1-W3）：
     * DB 来源限时 5s 查询少量样例行，SERVICE 来源只读采样结果表（不触发采集），
     * 样例值经 MaskingService.maskForAgent 强制脱敏（不看角色豁免）。
     */
    public Map<String, Object> loadSourceSchema(String sourceId) {
        return loadSourceSchema(sourceId, null);
    }

    /**
     * 读取数据源（或某条需求绑定）的脱敏配置与样例字段：
     * bindingParams 非空时按绑定参数 + 变量模板解析后采样，校验参数白名单与变量定义。
     */
    public Map<String, Object> loadSourceSchema(String sourceId, Map<String, Object> bindingParams) {
        DataSourceEntity raw = sourceAppService.require(sourceId);
        DataSourceEntity view = sourceAppService.get(sourceId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceId", view.getSourceId());
        result.put("sourceName", view.getSourceName());
        result.put("sourceType", view.getSourceType());
        result.put("connConfig", parseJson(view.getConnConfig()));
        result.put("credentialRef", view.getCredentialRef());
        result.put("credentialSummary", view.getCredentialSummary());
        result.put("defaultConfig", parseJson(view.getDefaultConfig()));
        result.put("variableDefs", sourceAppService.variableDefsOf(raw));
        result.put("bindingConfig", bindingParams == null ? null : bindingParams);
        result.put("authBasis", view.getAuthBasis());
        result.put("rateLimit", view.getRateLimit());
        result.put("minInterval", view.getMinInterval());
        result.put("healthStatus", view.getHealthStatus());
        result.put("status", view.getStatus());

        List<Map<String, Object>> fields = new ArrayList<>();
        int sampleRows = 0;
        String fieldsStatus;
        String fieldsNote;
        if ("DB".equalsIgnoreCase(raw.getSourceType())) {
            Map<String, Object> cfg = null;
            try {
                cfg = resolveRuntimeForAgent(raw, bindingParams);
                List<Map<String, Object>> rows = dbSourceAdapter.sample(cfg, SAMPLE_ROW_LIMIT);
                sampleRows = rows.size();
                fields = buildFieldProfiles(rows);
                if (rows.isEmpty()) {
                    fieldsStatus = "EMPTY";
                    fieldsNote = "样例查询未返回数据（表为空或 SQL 无结果），无法推断字段";
                } else {
                    fieldsStatus = "OK";
                    fieldsNote = "基于 " + rows.size() + " 行样例推断字段，样例值已强制脱敏";
                }
            } catch (Exception e) {
                fieldsStatus = "FAILED";
                fieldsNote = "样例字段拉取失败：" + sanitizeError(e.getMessage(), cfg);
                log.warn("Agent schema sample failed sourceId={}: {}", sourceId, e.getMessage());
            }
        } else if ("FILE".equalsIgnoreCase(raw.getSourceType()) || "API".equalsIgnoreCase(raw.getSourceType())) {
            Map<String, Object> cfg = null;
            try {
                cfg = resolveRuntimeForAgent(raw, bindingParams);
                SourceAdapter adapter = adapterFactory.get(raw.getSourceType().toUpperCase(Locale.ROOT));
                List<Map<String, Object>> rows = adapter.fetch(cfg, SAMPLE_ROW_LIMIT);
                sampleRows = rows.size();
                fields = buildFieldProfiles(rows);
                if (rows.isEmpty()) {
                    fieldsStatus = "EMPTY";
                    fieldsNote = "样例拉取未返回数据，无法推断字段";
                } else {
                    fieldsStatus = "OK";
                    fieldsNote = "基于 " + rows.size() + " 行样例推断字段，样例值已强制脱敏";
                }
            } catch (Exception e) {
                fieldsStatus = "FAILED";
                fieldsNote = "样例字段拉取失败：" + sanitizeError(e.getMessage(), cfg);
                log.warn("Agent schema sample failed sourceId={}: {}", sourceId, e.getMessage());
            }
        } else if ("SERVICE".equalsIgnoreCase(raw.getSourceType())) {
            Map<String, Object> cfg = null;
            try {
                cfg = resolveRuntimeForAgent(raw, bindingParams);
                List<Map<String, Object>> rows = dataServiceSourceAdapter.sampleResult(cfg, SAMPLE_ROW_LIMIT);
                sampleRows = rows.size();
                fields = buildFieldProfiles(rows);
                if (rows.isEmpty()) {
                    fieldsStatus = "EMPTY";
                    fieldsNote = "结果表暂无样例数据（只读采样，未触发采集），无法推断字段";
                } else {
                    fieldsStatus = "OK";
                    fieldsNote = "基于结果表 " + rows.size() + " 行样例推断字段（只读采样，未触发采集），样例值已强制脱敏";
                }
            } catch (Exception e) {
                fieldsStatus = "FAILED";
                fieldsNote = "样例字段拉取失败：" + sanitizeError(e.getMessage(), cfg);
                log.warn("Agent schema sample failed sourceId={}: {}", sourceId, e.getMessage());
            }
        } else {
            fieldsStatus = "UNSUPPORTED";
            fieldsNote = "当前数据源类型暂不支持样例字段拉取：" + raw.getSourceType();
        }
        result.put("fields", fields);
        result.put("fieldsStatus", fieldsStatus);
        result.put("fieldsNote", fieldsNote);
        result.put("sampleRows", sampleRows);
        auditService.record("agent", "source_schema.sample", sourceId,
                "sourceType=" + raw.getSourceType() + " status=" + fieldsStatus + " fields=" + fields.size());
        return result;
    }

    /** Agent 采样配置解析：无绑定参数走旧路径；带绑定参数时合并四层配置并做变量/模板解析。 */
    private Map<String, Object> resolveRuntimeForAgent(DataSourceEntity raw, Map<String, Object> bindingParams) {
        if (bindingParams == null || bindingParams.isEmpty()) {
            return sourceConfigResolver.resolve(raw);
        }
        Map<String, Object> merged = sourceConfigResolver.resolve(raw, bindingParams);
        List<ParamTemplateResolver.VariableDef> defs = sourceAppService.variableDefsOf(raw);
        Map<String, String> businessVars = templateResolver.resolveVariableValues(defs, bindingParams.get("variables"));
        Map<String, String> systemVars = templateResolver.systemVars(null, null, null, SAMPLE_ROW_LIMIT, 1, null);
        return templateResolver.resolveConfig(raw.getSourceType(), merged, businessVars, systemVars);
    }

    /** 写入 Agent 执行轨迹：按 trace_id + seq 幂等，append-only。 */
    public Map<String, Object> recordTrace(AiToolRequests.Trace req) {
        if (req == null || !StringUtils.hasText(req.traceId())) {
            throw BizException.badRequest("traceId 不能为空");
        }
        if (req.seq() == null || req.seq() < 0) {
            throw BizException.badRequest("seq 不能为空且不能为负数");
        }
        if (!StringUtils.hasText(req.stage())) {
            throw BizException.badRequest("stage 不能为空");
        }
        String traceId = req.traceId().trim();
        AgentTrace existing = traceMapper.selectOne(new LambdaQueryWrapper<AgentTrace>()
                .eq(AgentTrace::getTraceId, traceId)
                .eq(AgentTrace::getSeq, req.seq())
                .last("limit 1"));
        if (existing != null) {
            return traceResult(existing, true);
        }
        AgentTrace t = new AgentTrace();
        t.setTraceId(traceId);
        t.setSeq(req.seq());
        t.setStage(req.stage().trim());
        t.setDemandId(trimToNull(req.demandId()));
        t.setInputRef(trimToNull(req.inputRef()));
        t.setPromptVersion(trimToNull(req.promptVersion()));
        t.setSkillVersion(trimToNull(req.skillVersion()));
        t.setModel(trimToNull(req.model()));
        t.setTokens(req.tokens() == null || req.tokens() < 0 ? 0 : req.tokens());
        t.setOutputRef(trimToNull(req.outputRef()));
        t.setCreateTime(LocalDateTime.now());
        traceMapper.insert(t);
        auditService.record("agent", "trace.record", traceId,
                "stage=" + t.getStage() + " seq=" + t.getSeq() + " demandId=" + t.getDemandId());
        return traceResult(t, false);
    }

    /** 保存脚本草稿：落 custom_script（status=草稿），按 demand_id + content_hash 天然幂等。 */
    public Map<String, Object> saveScriptDraft(AiToolRequests.ScriptDraft req) {
        if (req == null || !StringUtils.hasText(req.demandId())) {
            throw BizException.badRequest("demandId 不能为空");
        }
        if (!StringUtils.hasText(req.content())) {
            throw BizException.badRequest("content 不能为空");
        }
        String language = StringUtils.hasText(req.language()) ? req.language().trim() : "python";
        if (!ALLOWED_LANGUAGES.contains(language)) {
            throw BizException.badRequest("language 仅支持 python/javascript");
        }
        DemandApi.Snapshot snap = requireDemand(req.demandId());
        String demandId = snap.demandId();
        String contentHash = sha256Hex(req.content());

        List<Map<String, Object>> existing = bizJdbc.queryForList(
                "SELECT script_id, status, version FROM custom_script "
                        + "WHERE demand_id = ? AND content_hash = ? ORDER BY create_time ASC LIMIT 1",
                demandId, contentHash);
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            String existingId = String.valueOf(row.get("script_id"));
            Map<String, Object> result = scriptDraftResult(existingId, demandId,
                    String.valueOf(row.get("status")), contentHash,
                    ((Number) row.get("version")).intValue(), true);
            attachScriptCheck(result, existingId, req.traceId());
            return result;
        }

        Integer nextVersion = bizJdbc.queryForObject(
                "SELECT COALESCE(MAX(version), 0) + 1 FROM custom_script WHERE demand_id = ?",
                Integer.class, demandId);
        int version = nextVersion == null ? 1 : nextVersion;
        String scriptId = Ids.id("SC");
        String defaultName = (snap.demandName() == null ? demandId : snap.demandName()) + " 采集脚本";
        String name = StringUtils.hasText(req.name()) ? req.name().trim() : defaultName;
        if (name.length() > 128) {
            name = name.substring(0, 128);
        }
        String dependencyManifest = req.dependencyManifest() == null || req.dependencyManifest().isEmpty()
                ? null : toJson(req.dependencyManifest());
        String params = req.params() == null ? null : toJson(req.params());

        bizJdbc.update("INSERT INTO custom_script (script_id, demand_id, name, language, content, content_hash, "
                        + "version, owner_id, dependency_manifest, params, status, create_time, update_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(3), NOW(3))",
                scriptId, demandId, name, language, req.content(), contentHash, version,
                trimToNull(snap.ownerId()), dependencyManifest, params, STATUS_DRAFT);
        auditService.record("agent", "script_draft.save", scriptId,
                "demandId=" + demandId + " hash=" + contentHash + " traceId=" + req.traceId());
        Map<String, Object> result = scriptDraftResult(scriptId, demandId, STATUS_DRAFT, contentHash, version, false);
        attachScriptCheck(result, scriptId, req.traceId());
        return result;
    }

    /**
     * AI 生成草稿后落 script_version 快照（source=agent）并按当前内容执行静态安全检查，
     * 将检查结果（last_check_*）回写给工具调用方；检查失败不阻碍保存（仍为草稿，但不允许提交审批）。
     */
    private void attachScriptCheck(Map<String, Object> result, String scriptId, String traceId) {
        String note = StringUtils.hasText(traceId) ? "AI 生成脚本草稿 traceId=" + traceId : "AI 生成脚本草稿";
        try {
            Map<String, Object> check = scriptService.snapshotAndCheck(scriptId, note);
            String status = String.valueOf(check.get("status"));
            result.put("checkStatus", status);
            result.put("checkOk", check.get("ok"));
            result.put("checkFresh", check.get("checkFresh"));
            result.put("checkSummary", check.get("lastCheckSummary"));
            result.put("checkErrorCount", check.get("errorCount"));
            result.put("checkWarningCount", check.get("warningCount"));
            result.put("checkFindings", check.get("findings"));
            result.put("note", "FAIL".equals(status)
                    ? "草稿已保存，但静态安全检查未通过（存在阻断问题），需修复后重新保存草稿再提交审批；可在脚本工作台查看检查问题并试运行"
                    : "草稿已保存并通过静态安全检查（" + status + "），可到脚本工作台试运行、调整参数后提交审批");
        } catch (Exception e) {
            result.put("checkStatus", "ERROR");
            result.put("checkFresh", false);
            result.put("note", "草稿已保存，但静态安全检查执行失败：" + e.getMessage());
        }
    }

    /**
     * 字段映射草稿（P1-W3）：校验通过后落 agent_mapping_draft（status=草稿），
     * 按 demand_id + content_hash 幂等；审批前不写 field_mapping，避免污染已生效映射。
     */
    public Map<String, Object> saveMappingDraft(AiToolRequests.MappingDraft req) {
        if (req == null || !StringUtils.hasText(req.demandId())) {
            throw BizException.badRequest("demandId 不能为空");
        }
        DemandApi.Snapshot snap = requireDemand(req.demandId());
        List<AiToolRequests.MappingItem> items = req.mappings() == null ? List.of() : req.mappings();
        List<String> issues = new ArrayList<>();
        List<Map<String, Object>> normalized = new ArrayList<>();
        Set<String> seenResultFields = new LinkedHashSet<>();
        if (items.isEmpty()) {
            issues.add("mappings 不能为空");
        }
        for (int i = 0; i < items.size(); i++) {
            AiToolRequests.MappingItem m = items.get(i);
            String prefix = "mappings[" + i + "]";
            if (m == null) {
                issues.add(prefix + " 为空");
                continue;
            }
            String resultField = trimToNull(m.resultField());
            String sourceField = trimToNull(m.sourceField());
            String dataType = normalizeDataType(m.dataType());
            String tableKey = DemandApi.normalizeTableKey(m.tableKey());
            if (resultField == null) {
                issues.add(prefix + ".resultField 不能为空");
            } else if (resultField.length() > 255) {
                issues.add(prefix + ".resultField 超过 255 个字符：" + resultField);
            } else if (!seenResultFields.add(tableKey.toLowerCase(Locale.ROOT) + "::"
                    + resultField.toLowerCase(Locale.ROOT))) {
                // 目标字段允许跨结果表重名，同一结果表内仍唯一
                issues.add(prefix + ".resultField 在同一结果表内重复：" + resultField);
            }
            if (sourceField == null) {
                issues.add(prefix + ".sourceField 不能为空");
            }
            if (!ALLOWED_DATA_TYPES.contains(dataType)) {
                issues.add(prefix + ".dataType 不支持：" + dataType
                        + "（允许：字符串/整型/浮点/日期/布尔；整数/小数自动归一为整型/浮点）");
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("resultField", resultField);
            row.put("sourceField", sourceField);
            row.put("dataType", dataType);
            row.put("transformRule", trimToNull(m.transformRule()));
            row.put("validateRule", trimToNull(m.validateRule()));
            row.put("defaultValue", trimToNull(m.defaultValue()));
            row.put("required", Boolean.TRUE.equals(m.required()));
            row.put("tableKey", tableKey);
            // 业务含义为空时默认取目标字段
            row.put("bizMeaning", StringUtils.hasText(m.bizMeaning()) ? m.bizMeaning().trim() : resultField);
            normalized.add(row);
        }
        boolean valid = issues.isEmpty();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("demandId", snap.demandId());
        result.put("valid", valid);
        result.put("issues", issues);
        result.put("normalized", normalized);
        result.put("persisted", false);
        result.put("deduplicated", false);
        if (!valid) {
            result.put("note", "校验未通过，未落库（修复 issues 后可重新提交）");
            auditService.record("agent", "mapping_draft.invalid", snap.demandId(),
                    "count=" + items.size() + " issues=" + issues.size() + " traceId=" + req.traceId());
            return result;
        }

        String itemsJson = toJson(normalized);
        String contentHash = sha256Hex(itemsJson);
        List<Map<String, Object>> existing = bizJdbc.queryForList(
                "SELECT draft_id, status FROM agent_mapping_draft WHERE demand_id = ? AND content_hash = ? LIMIT 1",
                snap.demandId(), contentHash);
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            result.put("persisted", true);
            result.put("deduplicated", true);
            result.put("draftId", String.valueOf(row.get("draft_id")));
            result.put("status", String.valueOf(row.get("status")));
            result.put("contentHash", contentHash);
            result.put("note", "相同映射草稿已存在（幂等返回，不重复创建）");
            return result;
        }
        String draftId = Ids.id("MD");
        bizJdbc.update("INSERT INTO agent_mapping_draft (draft_id, demand_id, trace_id, items_json, content_hash, "
                        + "issue_count, status, create_time, update_time) VALUES (?, ?, ?, ?, ?, 0, ?, NOW(3), NOW(3))",
                draftId, snap.demandId(), trimToNull(req.traceId()), itemsJson, contentHash, STATUS_DRAFT);
        auditService.record("agent", "mapping_draft.save", draftId,
                "demandId=" + snap.demandId() + " count=" + normalized.size() + " hash=" + contentHash
                        + " traceId=" + req.traceId());
        result.put("persisted", true);
        result.put("draftId", draftId);
        result.put("status", STATUS_DRAFT);
        result.put("contentHash", contentHash);
        result.put("note", "映射草稿已落 agent_mapping_draft（未写 field_mapping），提交审批并通过后再由人工应用");
        return result;
    }

    /**
     * 提交审批（高危操作，P1-W4 接 FR-11 审批流）：
     * 工具层强制校验 confirmed_by_user=true，否则 403；
     * ai_script → FR-11 biz_type=SCRIPT；ai_mapping → biz_type=MAPPING；草稿置「待审批」进入审批中心待办。
     */
    public Map<String, Object> submitApproval(AiToolRequests.ApprovalSubmit req) {
        if (req == null || !StringUtils.hasText(req.bizType()) || !StringUtils.hasText(req.bizId())) {
            throw BizException.badRequest("bizType 与 bizId 不能为空");
        }
        if (!Boolean.TRUE.equals(req.confirmedByUser())) {
            throw BizException.forbidden("高危操作需人工二次确认（confirmed_by_user=true）");
        }
        String bizType = req.bizType().trim();
        String frBizType;
        if ("ai_script".equals(bizType)) {
            frBizType = "SCRIPT";
        } else if ("ai_mapping".equals(bizType)) {
            frBizType = "MAPPING";
        } else {
            throw BizException.badRequest("P1 仅支持 ai_script / ai_mapping 提交审批");
        }
        String bizId = req.bizId().trim();
        List<Map<String, Object>> flows = bizJdbc.queryForList(
                "SELECT flow_id, flow_name FROM approval_flow WHERE biz_type = ? AND status = '启用' LIMIT 1",
                frBizType);
        if (flows.isEmpty()) {
            throw BizException.conflict("未配置 " + frBizType + " 审批流");
        }
        Map<String, Object> flow = flows.get(0);
        boolean deduplicated = false;
        if ("SCRIPT".equals(frBizType)) {
            List<Map<String, Object>> rows = bizJdbc.queryForList(
                    "SELECT script_id, status FROM custom_script WHERE script_id = ? LIMIT 1", bizId);
            if (rows.isEmpty()) {
                throw BizException.notFound("脚本草稿不存在：" + bizId);
            }
            String status = String.valueOf(rows.get(0).get("status"));
            if (STATUS_PENDING_APPROVAL.equals(status)) {
                deduplicated = true;
            } else if (!STATUS_DRAFT.equals(status)) {
                throw BizException.conflict("当前脚本状态不允许提交审批：" + status);
            } else {
                // 与工作台提交审批同口径：按当前内容重新检查静态安全准入，未通过（存在阻断问题）则拒绝提交
                try {
                    scriptService.submitApproval(bizId, req.opinion());
                } catch (BizException e) {
                    auditService.record("agent", "approval.submit.rejected", bizId,
                            "bizType=" + bizType + " reason=" + e.getMessage() + " traceId=" + req.traceId());
                    throw e;
                }
            }
        } else {
            List<Map<String, Object>> rows = bizJdbc.queryForList(
                    "SELECT draft_id, status FROM agent_mapping_draft WHERE draft_id = ? LIMIT 1", bizId);
            if (rows.isEmpty()) {
                throw BizException.notFound("映射草稿不存在：" + bizId);
            }
            String status = String.valueOf(rows.get(0).get("status"));
            if (STATUS_PENDING_APPROVAL.equals(status)) {
                deduplicated = true;
            } else if (!STATUS_DRAFT.equals(status)) {
                throw BizException.conflict("当前映射草稿状态不允许提交审批：" + status);
            } else {
                bizJdbc.update("UPDATE agent_mapping_draft SET status = ?, submit_time = NOW(3), update_time = NOW(3) "
                        + "WHERE draft_id = ? AND status = ?", STATUS_PENDING_APPROVAL, bizId, STATUS_DRAFT);
            }
        }
        if (!deduplicated) {
            auditService.record("agent", "approval.submit", bizId,
                    "bizType=" + bizType + " frBizType=" + frBizType + " flowId=" + flow.get("flow_id")
                            + " highRiskConfirm=true traceId=" + req.traceId() + " opinion=" + req.opinion());
        }
        Map<String, Object> flowInfo = new LinkedHashMap<>();
        flowInfo.put("flowId", flow.get("flow_id"));
        flowInfo.put("flowName", flow.get("flow_name"));
        flowInfo.put("bizType", frBizType);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("bizId", bizId);
        result.put("bizType", bizType);
        result.put("status", STATUS_PENDING_APPROVAL);
        result.put("deduplicated", deduplicated);
        result.put("approvalFlowConnected", true);
        result.put("approvalFlow", flowInfo);
        result.put("note", "已进入 FR-11 审批中心（bizType=" + frBizType + "）待办；审批通过前不影响已生效配置");
        return result;
    }

    /**
     * Token 配额消费（P1 配额与降级）：按 scope + 自然日累计；
     * Redis 不可用时降级本地单实例计数并标记 degraded，不阻断 Agent 主流程。
     */
    public Map<String, Object> consumeQuota(AiToolRequests.QuotaConsume req) {
        if (req == null || !StringUtils.hasText(req.scope())) {
            throw BizException.badRequest("scope 不能为空");
        }
        int tokens = req.tokens() == null ? 0 : req.tokens();
        if (tokens < 0) {
            throw BizException.badRequest("tokens 不能为负数");
        }
        String scope = req.scope().trim();
        if (scope.length() > 64) {
            throw BizException.badRequest("scope 长度不能超过 64");
        }
        String safeScope = scope.replaceAll("[^A-Za-z0-9_-]", "_");
        LocalDate today = LocalDate.now();
        String day = today.format(DateTimeFormatter.BASIC_ISO_DATE);
        String key = "sdp:agent:quota:" + safeScope + ":" + day;
        long used = 0;
        boolean degraded = false;
        if (redisEnabled) {
            try {
                if (tokens > 0) {
                    Long count = redisTemplate.opsForValue().increment(key, tokens);
                    used = count == null ? 0 : count;
                    long ttlSeconds = Math.max(60, Duration.between(LocalDateTime.now(),
                            today.plusDays(1).atStartOfDay()).getSeconds() + 60);
                    redisTemplate.expire(key, Duration.ofSeconds(ttlSeconds));
                } else {
                    String cached = redisTemplate.opsForValue().get(key);
                    used = StringUtils.hasText(cached) ? Long.parseLong(cached.trim()) : 0;
                }
            } catch (Exception e) {
                degraded = true;
                used = localQuota.compute(key, (k, old) -> (old == null ? 0 : old) + tokens);
                log.warn("Agent Token 配额 Redis 计数失败，降级本地计数 key={} err={}", key, e.getMessage());
            }
        } else {
            degraded = true;
            used = localQuota.compute(key, (k, old) -> (old == null ? 0 : old) + tokens);
        }
        boolean limited = dailyTokenLimit > 0;
        boolean exceeded = limited && used > dailyTokenLimit;
        long remaining = limited ? Math.max(0, dailyTokenLimit - used) : -1;
        if (exceeded) {
            auditService.record("agent", "quota.exceeded", safeScope,
                    "day=" + day + " used=" + used + " limit=" + dailyTokenLimit);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", scope);
        result.put("day", day);
        result.put("used", used);
        result.put("limit", dailyTokenLimit);
        result.put("remaining", remaining);
        result.put("exceeded", exceeded);
        result.put("degraded", degraded);
        result.put("note", exceeded ? "配额超限，Agent 应降级为模板/规则模式"
                : (degraded ? "Redis 不可用，已降级本地计数" : "ok"));
        return result;
    }

    /**
     * 迭代四：对话式 AI 统一工具执行入口。
     * 每个工具先按透传的真实用户校验功能权限，高危写操作再校验 confirmedByUser=true；
     * 执行结果统一记录审计（module=agent, action=tool.<name>）。
     */
    public Map<String, Object> executeTool(AiToolRequests.ToolExecute req) {
        if (req == null || !StringUtils.hasText(req.tool())) {
            throw BizException.badRequest("tool 不能为空");
        }
        String tool = req.tool().trim();
        Map<String, Object> args = req.args() == null ? Map.of() : req.args();
        String traceId = trimToNull(req.traceId());
        Map<String, Object> result;
        switch (tool) {
            case "get_demand_overview" -> {
                requirePermission("demand:view");
                result = loadDemand(requireArg(args, "demandId"));
            }
            case "list_demands" -> {
                requirePermission("demand:view");
                result = listDemands(args);
            }
            case "create_demand" -> {
                requirePermission("demand:create");
                requireConfirm(req, tool);
                result = createDemand(args);
            }
            case "get_source_schema" -> {
                requirePermission("source:view");
                result = loadSourceSchemaTool(args);
            }
            case "list_sources" -> {
                requirePermission("source:view");
                result = listSources(args);
            }
            case "create_source" -> {
                requirePermission("source:manage");
                requireConfirm(req, tool);
                result = createSource(args);
            }
            case "test_source" -> {
                requirePermission("source:manage");
                result = testSource(args);
            }
            case "bind_demand_source" -> {
                requirePermission("source:manage");
                requireConfirm(req, tool);
                result = bindDemandSource(args);
            }
            case "update_technical_mappings" -> {
                requirePermission("demand:mapping_edit");
                requireConfirm(req, tool);
                result = updateTechnicalMappings(args);
            }
            case "create_job" -> {
                requirePermission("job:config");
                requireConfirm(req, tool);
                result = createJob(args);
            }
            case "run_job" -> {
                requirePermission("job:run");
                requireConfirm(req, tool);
                result = runJob(args);
            }
            case "list_jobs" -> {
                requirePermission("job:view");
                result = listJobs(args);
            }
            case "list_job_executions" -> {
                requirePermission("job:view");
                result = listJobExecutions(args);
            }
            case "results_summary" -> {
                requirePermission("result:view");
                result = resultsSummary(args);
            }
            case "list_pending_approvals" -> {
                requirePermission("approval:view");
                result = listPendingApprovals(args);
            }
            case "get_approval_detail" -> {
                requirePermission("approval:view");
                result = getApprovalDetail(args);
            }
            case "get_demand_version_diff" -> {
                requirePermission("demand:view");
                result = getDemandVersionDiff(args);
            }
            case "assess_demand_feasibility" -> {
                requirePermission("demand:view");
                result = assessDemandFeasibility(args);
            }
            case "quality_overview" -> {
                requirePermission("quality:view");
                result = qualityOverview(args);
            }
            case "quality_root_cause" -> {
                requirePermission("quality:view");
                result = qualityRootCause(args);
            }
            case "quality_rule_advice" -> {
                requirePermission("quality:view");
                result = qualityRuleAdvice(args);
            }
            case "update_quality_rule" -> {
                requirePermission("quality:manage");
                requireConfirm(req, tool);
                result = updateQualityRule(args);
            }
            case "alert_overview" -> {
                requirePermission("monitor:view");
                result = alertOverview(args);
            }
            case "audit_summary" -> {
                requirePermission("audit:view");
                result = auditSummary(args);
            }
            case "governance_compliance_check" -> {
                requirePermission("audit:view");
                result = governanceComplianceCheck(args);
            }
            case "get_lineage_impact" -> {
                requirePermission("lineage:view");
                result = getLineageImpact(args);
            }
            case "search_knowledge" -> result = searchKnowledge(args);
            default -> throw BizException.badRequest("未知工具：" + tool);
        }
        String bizId = traceId;
        if (result != null) {
            for (String key : List.of("demandId", "sourceId", "jobId", "draftId", "scriptId", "ruleId")) {
                Object v = result.get(key);
                if (v != null && StringUtils.hasText(String.valueOf(v))) {
                    bizId = String.valueOf(v);
                    break;
                }
            }
        }
        auditService.record("agent", "tool." + tool, bizId == null ? tool : bizId,
                "traceId=" + traceId + " confirmed=" + Boolean.TRUE.equals(req.confirmedByUser()));
        return result;
    }

    private void requirePermission(String perm) {
        if (!SecurityUtils.hasPermission(perm)) {
            throw BizException.forbidden("当前用户缺少功能权限：" + perm);
        }
    }

    private void requireConfirm(AiToolRequests.ToolExecute req, String tool) {
        if (!Boolean.TRUE.equals(req.confirmedByUser())) {
            throw BizException.forbidden("高危操作「" + tool + "」需用户二次确认（confirmedByUser=true）");
        }
    }

    private String requireArg(Map<String, Object> args, String key) {
        String v = argStr(args, key);
        if (v == null) {
            throw BizException.badRequest("缺少参数：" + key);
        }
        return v;
    }

    private String argStr(Map<String, Object> args, String key) {
        if (args == null) {
            return null;
        }
        Object v = args.get(key);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private Integer argIntOrNull(Map<String, Object> args, String key) {
        if (args == null) {
            return null;
        }
        Object v = args.get(key);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private int argInt(Map<String, Object> args, String key, int def) {
        Integer v = argIntOrNull(args, key);
        return v == null ? def : v;
    }

    private boolean argBool(Map<String, Object> args, String key, boolean def) {
        if (args == null || args.get(key) == null) {
            return def;
        }
        Object v = args.get(key);
        if (v instanceof Boolean b) {
            return b;
        }
        return "true".equalsIgnoreCase(String.valueOf(v).trim());
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private Map<String, Object> listDemands(Map<String, Object> args) {
        String status = argStr(args, "status");
        String keyword = argStr(args, "keyword");
        int limit = clamp(argInt(args, "limit", 10), 1, 30);
        boolean mine = argBool(args, "mine", false);
        com.company.sdp.common.PageResult<CollectDemand> page =
                demandAppService.page(1, limit, status, keyword, mine);
        List<Map<String, Object>> list = new ArrayList<>();
        for (CollectDemand d : page.getList()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("demandId", d.getDemandId());
            m.put("demandName", d.getDemandName());
            m.put("status", d.getStatus());
            m.put("sourceId", d.getSourceId());
            m.put("sourceType", d.getSourceType());
            m.put("ownerId", d.getOwnerId());
            m.put("ownerName", d.getOwnerName());
            m.put("mappingComplete", d.getMappingComplete());
            m.put("missingMappingCount", d.getMissingMappingCount());
            m.put("jobCount", d.getJobCount());
            m.put("updateTime", d.getUpdateTime());
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.getTotal());
        out.put("list", list);
        return out;
    }

    /** 高危：需求提交者创建采集需求（初始状态待审核，归属当前用户；字段上限 150）。 */
    private Map<String, Object> createDemand(Map<String, Object> args) {
        String demandName = requireArg(args, "demandName");
        if (demandName.length() > 100) {
            throw BizException.badRequest("需求名称不能超过 100 个字符");
        }
        String authBasis = requireArg(args, "authBasis");
        if (authBasis.length() > 64) {
            throw BizException.badRequest("授权依据不能超过 64 个字符");
        }
        String resultTableName = argStr(args, "resultTableName");
        if (resultTableName != null && resultTableName.length() > 128) {
            throw BizException.badRequest("结果表名不能超过 128 个字符");
        }
        Integer priority = argIntOrNull(args, "priority");
        if (priority == null) {
            priority = 3;
        }
        if (priority < 1 || priority > 5) {
            throw BizException.badRequest("优先级范围 1-5");
        }
        Object rawFields = args.get("fields");
        if (rawFields == null) {
            rawFields = args.get("fieldList");
        }
        if (!(rawFields instanceof List<?> list) || list.isEmpty()) {
            throw BizException.badRequest("字段清单不能为空（fields）");
        }
        if (list.size() > MAX_CREATE_DEMAND_FIELDS) {
            throw BizException.badRequest("字段数量不能超过 " + MAX_CREATE_DEMAND_FIELDS + " 个");
        }
        List<DemandDTO.FieldItem> fields = new ArrayList<>(list.size());
        Set<String> seenFields = new LinkedHashSet<>();
        Set<String> tableKeys = new LinkedHashSet<>();
        boolean hasBlankTableKey = false;
        int index = 0;
        for (Object raw : list) {
            index++;
            if (!(raw instanceof Map<?, ?> rawMap)) {
                throw BizException.badRequest("fields 第 " + index + " 项格式不正确");
            }
            Map<String, Object> im = castMap(rawMap);
            String resultField = argStr(im, "resultField");
            if (resultField == null) {
                throw BizException.badRequest("fields 第 " + index + " 项缺少 resultField");
            }
            if (resultField.length() > 255) {
                throw BizException.badRequest("目标字段「" + resultField + "」超过 255 个字符");
            }
            String tableKey = DemandApi.normalizeTableKey(argStr(im, "tableKey"));
            if (!tableKey.isEmpty() && !tableKey.matches("[A-Za-z0-9_]{1,40}")) {
                throw BizException.badRequest("所属结果表不合法（仅字母/数字/下划线，长度≤40）：" + tableKey);
            }
            if (tableKey.isEmpty()) {
                hasBlankTableKey = true;
            } else {
                tableKeys.add(tableKey);
            }
            String dedupeKey = tableKey.toLowerCase(Locale.ROOT) + "::" + resultField.toLowerCase(Locale.ROOT);
            if (!seenFields.add(dedupeKey)) {
                throw BizException.conflict("字段重复："
                        + (tableKey.isEmpty() ? resultField : tableKey + "." + resultField));
            }
            String dataType = normalizeDataType(argStr(im, "dataType"));
            if (!ALLOWED_DATA_TYPES.contains(dataType)) {
                throw BizException.badRequest("字段「" + resultField + "」数据类型不支持：" + dataType
                        + "（允许：字符串/整型/浮点/日期/布尔；整数/小数自动归一为整型/浮点）");
            }
            String sourceField = argStr(im, "sourceField");
            if (sourceField != null && sourceField.length() > 128) {
                throw BizException.badRequest("字段「" + resultField + "」源字段超过 128 个字符");
            }
            String transformRule = argStr(im, "transformRule");
            if (transformRule != null && transformRule.length() > 255) {
                throw BizException.badRequest("字段「" + resultField + "」转换规则超过 255 个字符");
            }
            String validateRule = argStr(im, "validateRule");
            if (validateRule != null && validateRule.length() > 255) {
                throw BizException.badRequest("字段「" + resultField + "」校验规则超过 255 个字符");
            }
            String defaultValue = argStr(im, "defaultValue");
            if (defaultValue != null && defaultValue.length() > 255) {
                throw BizException.badRequest("字段「" + resultField + "」默认值超过 255 个字符");
            }
            String bizMeaning = argStr(im, "bizMeaning");
            if (bizMeaning != null && bizMeaning.length() > 255) {
                throw BizException.badRequest("字段「" + resultField + "」业务含义超过 255 个字符");
            }
            Object requiredRaw = im.containsKey("isRequired") ? im.get("isRequired") : im.get("required");
            boolean required = Boolean.TRUE.equals(requiredRaw)
                    || "true".equalsIgnoreCase(String.valueOf(requiredRaw))
                    || "1".equals(String.valueOf(requiredRaw));
            DemandDTO.FieldItem item = new DemandDTO.FieldItem();
            item.setResultField(resultField);
            item.setSourceField(sourceField);
            item.setTableKey(tableKey);
            item.setDataType(dataType);
            item.setTransformRule(transformRule);
            item.setValidateRule(validateRule);
            item.setDefaultValue(defaultValue);
            item.setIsRequired(required);
            // 业务含义为空时默认取目标字段（可自行修改）
            item.setBizMeaning(StringUtils.hasText(bizMeaning) ? bizMeaning.trim() : resultField);
            fields.add(item);
        }
        if (!tableKeys.isEmpty() && hasBlankTableKey) {
            throw BizException.badRequest("多结果表场景下每个字段都必须填写 tableKey（结果表名）");
        }
        DemandDTO dto = new DemandDTO();
        dto.setDemandName(demandName);
        dto.setResultTableName(resultTableName);
        dto.setAuthBasis(authBasis);
        dto.setPriority(priority);
        dto.setUsageLimit(parseUsageLimitArg(args.get("usageLimit")));
        dto.setShareScope(argStr(args, "shareScope"));
        dto.setCrossBorder(argBool(args, "crossBorder", false));
        dto.setFieldList(fields);
        String description = argStr(args, "description");
        if (description == null) {
            description = argStr(args, "descText");
        }
        if (description != null) {
            if (description.length() > 10000) {
                throw BizException.badRequest("需求说明不能超过 10000 个字符");
            }
            dto.setDescHtml("<p>" + htmlEscape(description).replace("\r\n", "\n").replace("\n", "<br>") + "</p>");
        }
        CollectDemand created = demandAppService.create(dto);
        int tableCount = tableKeys.isEmpty() ? 1 : tableKeys.size();
        List<String> usage = new ArrayList<>();
        if (StringUtils.hasText(created.getUsageLimit())) {
            for (String item : created.getUsageLimit().split(",")) {
                if (StringUtils.hasText(item)) {
                    usage.add(item.trim());
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", created.getDemandId());
        out.put("demandName", created.getDemandName());
        out.put("status", created.getStatus());
        out.put("priority", created.getPriority());
        out.put("authBasis", created.getAuthBasis());
        out.put("usageLimit", usage);
        out.put("shareScope", created.getShareScope());
        out.put("crossBorder", created.getCrossBorder() != null && created.getCrossBorder() == 1);
        out.put("resultTableCount", tableCount);
        out.put("fieldCount", fields.size());
        out.put("note", "需求已创建并进入「待审核」，归属当前用户；可到需求详情补充说明或附件，审核通过后由采集执行者关联数据源");
        return out;
    }

    private List<String> parseUsageLimitArg(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object o : items) {
                if (o != null && StringUtils.hasText(String.valueOf(o))) {
                    out.add(String.valueOf(o).trim());
                }
            }
        } else if (raw != null) {
            for (String item : String.valueOf(raw).split("[,;、]")) {
                if (StringUtils.hasText(item)) {
                    out.add(item.trim());
                }
            }
        }
        return out;
    }

    private String htmlEscape(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private Map<String, Object> listSources(Map<String, Object> args) {
        String keyword = argStr(args, "keyword");
        String sourceType = argStr(args, "sourceType");
        int limit = clamp(argInt(args, "limit", 10), 1, 30);
        com.company.sdp.common.PageResult<DataSourceEntity> page =
                sourceAppService.page(1, limit, keyword, sourceType);
        List<Map<String, Object>> list = new ArrayList<>();
        for (DataSourceEntity s : page.getList()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sourceId", s.getSourceId());
            m.put("sourceName", s.getSourceName());
            m.put("sourceType", s.getSourceType());
            m.put("status", s.getStatus());
            m.put("healthStatus", s.getHealthStatus());
            m.put("rateLimit", s.getRateLimit());
            m.put("minInterval", s.getMinInterval());
            m.put("ownerId", s.getOwnerId());
            m.put("ownerName", s.getOwnerName());
            m.put("lastProbeTime", s.getLastProbeTime());
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.getTotal());
        out.put("list", list);
        return out;
    }

    /** 高危：创建数据源（归属当前用户），凭据经 SourceAppService 加密存储。 */
    private Map<String, Object> createSource(Map<String, Object> args) {
        SourceDTO dto = new SourceDTO();
        dto.setSourceName(requireArg(args, "sourceName"));
        dto.setSourceType(requireArg(args, "sourceType").toUpperCase(Locale.ROOT));
        Object cfg = args.get("connConfig");
        if (cfg == null) {
            throw BizException.badRequest("connConfig 不能为空");
        }
        dto.setConnConfig(cfg);
        Integer rate = argIntOrNull(args, "rateLimit");
        if (rate != null) {
            dto.setRateLimit(rate);
        }
        Integer minInterval = argIntOrNull(args, "minInterval");
        if (minInterval != null) {
            dto.setMinInterval(minInterval);
        }
        String status = argStr(args, "status");
        if (StringUtils.hasText(status)) {
            dto.setStatus(status);
        }
        DataSourceEntity created = sourceAppService.create(dto);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceId", created.getSourceId());
        out.put("sourceName", created.getSourceName());
        out.put("sourceType", created.getSourceType());
        out.put("status", created.getStatus());
        out.put("healthStatus", created.getHealthStatus());
        out.put("note", "数据源已创建并归属当前用户，可继续用 test_source 做连通性测试");
        return out;
    }

    /** get_source_schema：支持 sourceId 直接查询，或按 bindingId / demandId+sourceKey 按绑定带参采样。 */
    private Map<String, Object> loadSourceSchemaTool(Map<String, Object> args) {
        String sourceId = argStr(args, "sourceId");
        String bindingId = argStr(args, "bindingId");
        String demandId = argStr(args, "demandId");
        String sourceKey = argStr(args, "sourceKey");
        Map<String, Object> bindingParams = null;
        if (StringUtils.hasText(bindingId) || (StringUtils.hasText(demandId) && StringUtils.hasText(sourceKey))) {
            Map<String, Object> binding = resolveBindingRef(demandId, bindingId, sourceKey);
            if (!StringUtils.hasText(sourceId)) {
                sourceId = String.valueOf(binding.get("sourceId"));
            }
            // 按 demandId + sourceKey 解析时回填绑定的真实标识与缺省字段，便于调用方关联后续操作
            if (!StringUtils.hasText(bindingId) && binding.get("demandSourceId") != null) {
                bindingId = String.valueOf(binding.get("demandSourceId"));
            }
            if (!StringUtils.hasText(demandId) && binding.get("demandId") != null) {
                demandId = String.valueOf(binding.get("demandId"));
            }
            if (!StringUtils.hasText(sourceKey) && binding.get("sourceKey") != null) {
                sourceKey = String.valueOf(binding.get("sourceKey"));
            }
            Object cfg = binding.get("sourceConfig");
            bindingParams = cfg instanceof Map<?, ?> m ? castMap(m) : new LinkedHashMap<>();
            if (args.get("bindingParams") instanceof Map<?, ?> bp) {
                Map<String, Object> merged = new LinkedHashMap<>(bindingParams);
                merged.putAll(castMap(bp));
                bindingParams = merged;
            }
        } else if (args.get("bindingParams") instanceof Map<?, ?> bp) {
            bindingParams = castMap(bp);
        }
        if (!StringUtils.hasText(sourceId)) {
            throw BizException.badRequest("缺少 sourceId，或提供 bindingId / demandId + sourceKey");
        }
        Map<String, Object> out = loadSourceSchema(sourceId, bindingParams);
        if (StringUtils.hasText(bindingId)) {
            out.put("bindingId", bindingId);
        }
        if (StringUtils.hasText(demandId)) {
            out.put("demandId", demandId);
        }
        if (StringUtils.hasText(sourceKey)) {
            out.put("sourceKey", sourceKey);
        }
        return out;
    }

    /** 解析需求绑定引用：bindingId 直接查，或 demandId + sourceKey 匹配（无 sourceKey 取 default/首条）。 */
    private Map<String, Object> resolveBindingRef(String demandId, String bindingId, String sourceKey) {
        if (StringUtils.hasText(bindingId)) {
            DemandApi.Binding b = demandApi.binding(bindingId);
            if (b == null) {
                throw BizException.notFound("数据源绑定不存在：" + bindingId);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("demandSourceId", b.demandSourceId());
            m.put("demandId", b.demandId());
            m.put("sourceId", b.sourceId());
            m.put("sourceKey", b.sourceKey());
            m.put("sourceConfig", parseJson(b.sourceConfig()));
            return m;
        }
        if (!StringUtils.hasText(demandId)) {
            throw BizException.badRequest("缺少 demandId");
        }
        List<Map<String, Object>> list = demandAppService.sourceBindings(demandId);
        if (list.isEmpty()) {
            throw BizException.notFound("需求尚未绑定数据源：" + demandId);
        }
        for (Map<String, Object> b : list) {
            if (StringUtils.hasText(sourceKey) && sourceKey.equals(b.get("sourceKey"))) {
                return b;
            }
        }
        if (!StringUtils.hasText(sourceKey)) {
            for (Map<String, Object> b : list) {
                if ("default".equals(b.get("sourceKey"))) {
                    return b;
                }
            }
            return list.get(0);
        }
        throw BizException.notFound("需求未找到数据源绑定：" + sourceKey);
    }

    private Map<String, Object> testSource(Map<String, Object> args) {
        String sourceId = argStr(args, "sourceId");
        String bindingId = argStr(args, "bindingId");
        String demandId = argStr(args, "demandId");
        String sourceKey = argStr(args, "sourceKey");
        Map<String, Object> bindingParams = new LinkedHashMap<>();
        if (StringUtils.hasText(bindingId) || (StringUtils.hasText(demandId) && StringUtils.hasText(sourceKey))) {
            Map<String, Object> binding = resolveBindingRef(demandId, bindingId, sourceKey);
            if (!StringUtils.hasText(sourceId)) {
                sourceId = String.valueOf(binding.get("sourceId"));
            }
            if (!StringUtils.hasText(bindingId) && binding.get("demandSourceId") != null) {
                bindingId = String.valueOf(binding.get("demandSourceId"));
            }
            if (!StringUtils.hasText(demandId) && binding.get("demandId") != null) {
                demandId = String.valueOf(binding.get("demandId"));
            }
            if (!StringUtils.hasText(sourceKey) && binding.get("sourceKey") != null) {
                sourceKey = String.valueOf(binding.get("sourceKey"));
            }
            if (binding.get("sourceConfig") instanceof Map<?, ?> cfg) {
                bindingParams.putAll(castMap(cfg));
            }
        }
        if (!StringUtils.hasText(sourceId)) {
            throw BizException.badRequest("缺少 sourceId，或提供 bindingId / demandId + sourceKey");
        }
        // 试运行参数：支持 bindingParams 嵌套或顶层 variables/sourceConfig，以及绑定白名单采集键
        if (args.get("bindingParams") instanceof Map<?, ?> bp) {
            bindingParams.putAll(castMap(bp));
        }
        if (args.get("sourceConfig") instanceof Map<?, ?> sc) {
            bindingParams.putAll(castMap(sc));
        }
        if (args.get("variables") instanceof Map<?, ?> vars) {
            Map<String, Object> mergedVars = new LinkedHashMap<>();
            if (bindingParams.get("variables") instanceof Map<?, ?> old) {
                mergedVars.putAll(castMap(old));
            }
            mergedVars.putAll(castMap(vars));
            bindingParams.put("variables", mergedVars);
        }
        // 顶层直传的绑定采集键（如 sql/where/path/url/table/pageSize 等），排除控制参数
        Set<String> metaKeys = Set.of("sourceId", "bindingId", "demandId", "sourceKey", "bindingParams",
                "sourceConfig", "variables", "traceId", "confirmedByUser", "confirmed");
        for (Map.Entry<String, Object> e : args.entrySet()) {
            if (!metaKeys.contains(e.getKey()) && e.getValue() != null) {
                bindingParams.put(e.getKey(), e.getValue());
            }
        }
        Map<String, Object> tested = bindingParams.isEmpty()
                ? sourceAppService.test(sourceId)
                : sourceAppService.test(sourceId, bindingParams);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceId", sourceId);
        if (StringUtils.hasText(bindingId)) {
            out.put("bindingId", bindingId);
        }
        if (StringUtils.hasText(demandId)) {
            out.put("demandId", demandId);
        }
        if (StringUtils.hasText(sourceKey)) {
            out.put("sourceKey", sourceKey);
        }
        out.putAll(tested);
        return out;
    }

    /** 高危：关联需求与数据源（支持多源绑定：sourceKey/sourceConfig/variables）。 */
    private Map<String, Object> bindDemandSource(Map<String, Object> args) {
        String demandId = requireArg(args, "demandId");
        String sourceId = requireArg(args, "sourceId");
        DemandSourceDTO dto = new DemandSourceDTO();
        dto.setSourceId(sourceId);
        String sourceKey = argStr(args, "sourceKey");
        if (StringUtils.hasText(sourceKey)) {
            dto.setSourceKey(sourceKey);
        }
        if (args.get("sourceConfig") instanceof Map<?, ?> sc) {
            dto.setSourceConfig(castMap(sc));
        }
        if (args.get("variables") instanceof Map<?, ?> vars) {
            dto.setVariables(castMap(vars));
        }
        Integer sortNo = argIntOrNull(args, "sortNo");
        if (sortNo != null) {
            dto.setSortNo(sortNo);
        }
        Map<String, Object> binding = demandAppService.addBinding(demandId, dto);
        DemandApi.Snapshot snap = demandApi.load(demandId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", demandId);
        out.put("sourceId", sourceId);
        out.put("demandSourceId", binding.get("demandSourceId"));
        out.put("sourceKey", binding.get("sourceKey"));
        if (snap != null) {
            out.put("sourceType", snap.sourceType());
            out.put("status", snap.status());
        }
        out.put("note", "需求已关联数据源绑定；多源绑定后可调用 create_job（传 demandSourceId）为每个数据源分别创建任务");
        return out;
    }

    /**
     * 高危：补全技术映射。与现有映射合并非空/部分提交，最终全量提交给 DemandAppService，
     * 以通过其「必须提交全部字段、每字段需源字段或默认值」的校验。
     */
    private Map<String, Object> updateTechnicalMappings(Map<String, Object> args) {
        String demandId = requireArg(args, "demandId");
        Object raw = args.get("mappings");
        if (!(raw instanceof List<?> incomingList) || incomingList.isEmpty()) {
            throw BizException.badRequest("mappings 不能为空，需提供要补全的字段映射数组");
        }
        DemandApi.Snapshot snap = requireDemand(demandId);
        List<DemandApi.Mapping> existing = demandAppService.mappingSnapshot(snap.demandId());
        if (existing.isEmpty()) {
            throw BizException.conflict("需求尚无字段映射，无法补全技术映射");
        }
        // 目标字段允许跨结果表重名：按「结果表 + 目标字段」定位，单表内仍唯一
        Map<String, DemandDTO.FieldItem> merged = new LinkedHashMap<>();
        for (DemandApi.Mapping m : existing) {
            DemandDTO.FieldItem item = new DemandDTO.FieldItem();
            item.setResultField(m.resultField());
            item.setSourceField(m.sourceField());
            item.setTableKey(m.tableKey());
            item.setDataType(StringUtils.hasText(m.dataType()) ? m.dataType() : "字符串");
            item.setTransformRule(m.transformRule());
            item.setValidateRule(m.validateRule());
            item.setDefaultValue(m.defaultValue());
            item.setIsRequired(m.required());
            // 业务含义为空时默认取目标字段（可自行修改）
            item.setBizMeaning(StringUtils.hasText(m.bizMeaning()) ? m.bizMeaning() : m.resultField());
            merged.put(mappingKey(m.tableKey(), m.resultField()), item);
        }
        int touched = 0;
        List<DemandDTO.FieldItem> patched = new ArrayList<>();
        for (Object o : incomingList) {
            if (!(o instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> im = castMap(rawMap);
            String rf = argStr(im, "resultField");
            if (rf == null) {
                throw BizException.badRequest("mappings 项缺少 resultField");
            }
            if (rf.length() > 255) {
                throw BizException.badRequest("目标字段「" + rf + "」超过 255 个字符");
            }
            List<DemandDTO.FieldItem> candidates = merged.values().stream()
                    .filter(it -> rf.equalsIgnoreCase(String.valueOf(it.getResultField())))
                    .toList();
            if (candidates.isEmpty()) {
                throw BizException.badRequest("目标字段不存在：" + rf);
            }
            String key = im.containsKey("tableKey") ? DemandApi.normalizeTableKey(argStr(im, "tableKey")) : null;
            DemandDTO.FieldItem target;
            if (key != null) {
                // 优先按所属结果表精确匹配；跨表重名且未命中时仅允许唯一候选（视为调整所属结果表）
                target = candidates.stream()
                        .filter(it -> DemandApi.normalizeTableKey(it.getTableKey()).equals(key))
                        .findFirst()
                        .orElse(candidates.size() == 1 ? candidates.get(0) : null);
                if (target == null) {
                    throw BizException.conflict("存在多个同名字段「" + rf + "」，请指定正确的 tableKey");
                }
            } else {
                if (candidates.size() > 1) {
                    throw BizException.conflict("存在多个同名字段「" + rf + "」，请指定 tableKey");
                }
                target = candidates.get(0);
            }
            for (DemandDTO.FieldItem done : patched) {
                if (done == target) {
                    throw BizException.conflict("字段重复提交：" + rf);
                }
            }
            patched.add(target);
            if (im.containsKey("sourceField")) {
                target.setSourceField(trimToNull(argStr(im, "sourceField")));
            }
            if (im.containsKey("tableKey")) {
                target.setTableKey(DemandApi.normalizeTableKey(argStr(im, "tableKey")));
            }
            if (im.containsKey("dataType")) {
                target.setDataType(normalizeDataType(argStr(im, "dataType")));
            }
            if (im.containsKey("transformRule")) {
                target.setTransformRule(trimToNull(argStr(im, "transformRule")));
            }
            if (im.containsKey("validateRule")) {
                target.setValidateRule(trimToNull(argStr(im, "validateRule")));
            }
            if (im.containsKey("defaultValue")) {
                target.setDefaultValue(trimToNull(argStr(im, "defaultValue")));
            }
            if (im.containsKey("required") || im.containsKey("isRequired")) {
                Object rv = im.containsKey("required") ? im.get("required") : im.get("isRequired");
                target.setIsRequired(Boolean.TRUE.equals(rv) || "true".equalsIgnoreCase(String.valueOf(rv)));
            }
            if (im.containsKey("bizMeaning")) {
                target.setBizMeaning(trimToNull(argStr(im, "bizMeaning")));
            }
            touched++;
        }
        List<DemandDTO.FieldItem> fields = new ArrayList<>(merged.values());
        demandAppService.updateTechnicalMappings(snap.demandId(), fields);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", snap.demandId());
        out.put("updatedFields", fields.size());
        out.put("patchedFields", touched);
        out.put("note", "技术映射已保存并同步结果表，关联任务水位已重置");
        return out;
    }

    /** 字段定位键：结果表 + 目标字段（目标字段允许跨结果表重名，单表内唯一）。 */
    private String mappingKey(String tableKey, String resultField) {
        return DemandApi.normalizeTableKey(tableKey).toLowerCase(Locale.ROOT) + "::"
                + String.valueOf(resultField == null ? "" : resultField).trim().toLowerCase(Locale.ROOT);
    }

    /** 高危：创建采集任务（需求须已关联数据源且映射完整，Cron 合法；多源需指定 demandSourceId）。 */
    private Map<String, Object> createJob(Map<String, Object> args) {
        JobDTO dto = new JobDTO();
        dto.setDemandId(requireArg(args, "demandId"));
        String demandSourceId = argStr(args, "demandSourceId");
        if (StringUtils.hasText(demandSourceId)) {
            dto.setDemandSourceId(demandSourceId);
        }
        dto.setJobName(requireArg(args, "jobName"));
        dto.setCronExpr(requireArg(args, "cronExpr"));
        Object deps = args.get("dependsOn");
        if (deps instanceof List<?> depList) {
            List<String> ids = new ArrayList<>();
            for (Object d : depList) {
                if (d != null && StringUtils.hasText(String.valueOf(d))) {
                    ids.add(String.valueOf(d).trim());
                }
            }
            dto.setDependsOn(ids);
        } else if (deps instanceof String depStr && StringUtils.hasText(depStr)) {
            dto.setDependsOn(List.of(depStr.split(",")));
        }
        Integer concurrency = argIntOrNull(args, "concurrency");
        if (concurrency != null) {
            dto.setConcurrency(concurrency);
        }
        Integer retryTimes = argIntOrNull(args, "retryTimes");
        if (retryTimes != null) {
            dto.setRetryTimes(retryTimes);
        }
        Integer retryInterval = argIntOrNull(args, "retryInterval");
        if (retryInterval != null) {
            dto.setRetryInterval(retryInterval);
        }
        Integer timeout = argIntOrNull(args, "timeout");
        if (timeout != null) {
            dto.setTimeout(timeout);
        }
        dto.setNotifyUrl(argStr(args, "notifyUrl"));
        String execType = argStr(args, "execTypeDefault");
        if (StringUtils.hasText(execType)) {
            dto.setExecTypeDefault(execType);
        }
        String jobStatus = argStr(args, "jobStatus");
        if (StringUtils.hasText(jobStatus)) {
            dto.setJobStatus(jobStatus);
        }
        CollectJob job = jobAppService.create(dto);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", job.getJobId());
        out.put("jobName", job.getJobName());
        out.put("demandId", job.getDemandId());
        out.put("sourceId", job.getSourceId());
        out.put("demandSourceId", job.getDemandSourceId());
        out.put("sourceKey", job.getSourceKey());
        out.put("cronExpr", job.getCronExpr());
        out.put("jobStatus", job.getJobStatus());
        out.put("note", "采集任务已创建并关联需求；下一步可用 run_job 手动触发执行");
        return out;
    }

    /** 高危：手动触发任务执行（异步投递，不等执行完成）。 */
    private Map<String, Object> runJob(Map<String, Object> args) {
        String jobId = requireArg(args, "jobId");
        Map<String, Object> run = jobAppService.run(jobId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.putAll(run);
        out.put("note", "任务已异步投递执行，稍后用 list_job_executions / results_summary 查询执行结果与质量");
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private Map<String, Object> listJobs(Map<String, Object> args) {
        String demandId = argStr(args, "demandId");
        String status = argStr(args, "status");
        String keyword = argStr(args, "keyword");
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        StringBuilder sql = new StringBuilder("SELECT job_id AS jobId, job_name AS jobName, demand_id AS demandId, "
                + "source_id AS sourceId, demand_source_id AS demandSourceId, source_key AS sourceKey, "
                + "cron_expr AS cronExpr, job_status AS jobStatus, "
                + "last_exec_status AS lastExecStatus, last_exec_time AS lastExecTime, "
                + "exec_type_default AS execTypeDefault, owner_id AS ownerId FROM collect_job WHERE is_deleted = 0");
        List<Object> params = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id = ?");
            params.add(demandId);
        }
        if (StringUtils.hasText(status)) {
            sql.append(" AND job_status = ?");
            params.add(status);
        }
        if (StringUtils.hasText(keyword)) {
            sql.append(" AND (job_name LIKE ? OR job_id LIKE ?)");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        sql.append(" ORDER BY create_time DESC LIMIT ?");
        params.add(limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", bizJdbc.queryForList(sql.toString(), params.toArray()));
        return out;
    }

    private Map<String, Object> listJobExecutions(Map<String, Object> args) {
        String demandId = argStr(args, "demandId");
        String jobId = argStr(args, "jobId");
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", listExecutions(demandId, jobId, limit));
        return out;
    }

    private List<Map<String, Object>> listExecutions(String demandId, String jobId, int limit) {
        try {
            StringBuilder sql = new StringBuilder("SELECT log_id AS logId, job_id AS jobId, demand_id AS demandId, "
                    + "demand_source_id AS demandSourceId, source_key AS sourceKey, "
                    + "trace_id AS traceId, batch_no AS batchNo, start_time AS startTime, end_time AS endTime, "
                    + "duration, row_count AS rowCount, exec_status AS execStatus, exec_type AS execType, "
                    + "trigger_type AS triggerType, error_msg AS errorMsg FROM job_exec_log WHERE 1=1");
            List<Object> params = new ArrayList<>();
            if (StringUtils.hasText(demandId)) {
                sql.append(" AND demand_id = ?");
                params.add(demandId);
            }
            if (StringUtils.hasText(jobId)) {
                sql.append(" AND job_id = ?");
                params.add(jobId);
            }
            sql.append(" ORDER BY start_time DESC LIMIT ?");
            params.add(limit);
            List<Map<String, Object>> rows = resultJdbc.queryForList(sql.toString(), params.toArray());
            List<Map<String, Object>> out = new ArrayList<>(rows.size());
            for (Map<String, Object> row : rows) {
                out.add(truncateRow(row, "errorMsg", 240));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, Object> resultsSummary(Map<String, Object> args) {
        String demandId = argStr(args, "demandId");
        String jobId = argStr(args, "jobId");
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        List<Map<String, Object>> tables;
        try {
            StringBuilder sql = new StringBuilder("SELECT meta_id AS metaId, demand_id AS demandId, "
                    + "table_name AS tableName, table_key AS tableKey, display_name AS displayName, "
                    + "row_count AS rowCount, last_batch AS lastBatch, last_collect_time AS lastCollectTime, "
                    + "status FROM result_table_meta WHERE 1=1");
            List<Object> params = new ArrayList<>();
            if (StringUtils.hasText(demandId)) {
                sql.append(" AND demand_id = ?");
                params.add(demandId);
            }
            sql.append(" ORDER BY update_time DESC LIMIT ?");
            params.add(limit);
            tables = bizJdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception e) {
            tables = List.of();
        }
        List<Map<String, Object>> executions = listExecutions(demandId, jobId,
                clamp(argInt(args, "executionLimit", 5), 1, 20));
        List<Map<String, Object>> quality;
        try {
            StringBuilder sql = new StringBuilder("SELECT demand_id AS demandId, job_id AS jobId, batch_no AS batchNo, "
                    + "total_count AS totalCount, pass_count AS passCount, fail_count AS failCount, score, "
                    + "batch_passed AS batchPassed, check_time AS checkTime FROM quality_result WHERE 1=1");
            List<Object> params = new ArrayList<>();
            if (StringUtils.hasText(demandId)) {
                sql.append(" AND demand_id = ?");
                params.add(demandId);
            }
            if (StringUtils.hasText(jobId)) {
                sql.append(" AND job_id = ?");
                params.add(jobId);
            }
            sql.append(" ORDER BY check_time DESC LIMIT ?");
            params.add(clamp(argInt(args, "qualityLimit", 5), 1, 20));
            quality = resultJdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception e) {
            quality = List.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("resultTables", tables);
        out.put("recentExecutions", executions);
        out.put("recentQuality", quality);
        return out;
    }

    private Map<String, Object> listPendingApprovals(Map<String, Object> args) {
        String bizType = argStr(args, "bizType");
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        boolean all = !StringUtils.hasText(bizType) || "ALL".equalsIgnoreCase(bizType);
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("DEMAND", countBiz("SELECT COUNT(*) FROM collect_demand WHERE status = ?", DemandStateMachine.PENDING));
        counts.put("SCRIPT", countBiz("SELECT COUNT(*) FROM custom_script WHERE status = ?", "待审批"));
        counts.put("MAPPING", countBiz("SELECT COUNT(*) FROM agent_mapping_draft WHERE status = ?", "待审批"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("counts", counts);
        if (all || "DEMAND".equalsIgnoreCase(bizType)) {
            out.put("demands", bizJdbc.queryForList("SELECT demand_id AS demandId, demand_name AS demandName, status, "
                    + "owner_id AS ownerId, update_time AS updateTime FROM collect_demand WHERE status = ? "
                    + "ORDER BY update_time DESC LIMIT ?", DemandStateMachine.PENDING, limit));
        }
        if (all || "SCRIPT".equalsIgnoreCase(bizType)) {
            out.put("scripts", bizJdbc.queryForList("SELECT s.script_id AS scriptId, s.demand_id AS demandId, "
                    + "d.demand_name AS demandName, s.name AS name, s.language AS language, s.version AS version, "
                    + "s.status AS status, s.last_check_status AS lastCheckStatus, s.last_check_summary AS lastCheckSummary, "
                    + "s.update_time AS updateTime FROM custom_script s "
                    + "LEFT JOIN collect_demand d ON d.demand_id = s.demand_id "
                    + "WHERE s.status = ? ORDER BY s.update_time DESC LIMIT ?", "待审批", limit));
        }
        if (all || "MAPPING".equalsIgnoreCase(bizType)) {
            out.put("mappings", bizJdbc.queryForList("SELECT m.draft_id AS draftId, m.demand_id AS demandId, "
                    + "d.demand_name AS demandName, m.status AS status, m.submit_time AS submitTime, "
                    + "m.update_time AS updateTime FROM agent_mapping_draft m "
                    + "LEFT JOIN collect_demand d ON d.demand_id = m.demand_id "
                    + "WHERE m.status = ? ORDER BY m.submit_time DESC LIMIT ?", "待审批", limit));
        }
        return out;
    }

    private int countBiz(String sql, Object... params) {
        try {
            Integer n = bizJdbc.queryForObject(sql, Integer.class, params);
            return n == null ? 0 : n;
        } catch (Exception e) {
            return 0;
        }
    }

    private Map<String, Object> qualityOverview(Map<String, Object> args) {
        String demandId = argStr(args, "demandId");
        String jobId = argStr(args, "jobId");
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        StringBuilder sql = new StringBuilder("SELECT demand_id AS demandId, job_id AS jobId, batch_no AS batchNo, "
                + "total_count AS totalCount, pass_count AS passCount, fail_count AS failCount, score, "
                + "batch_passed AS batchPassed, check_time AS checkTime FROM quality_result WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id = ?");
            params.add(demandId);
        }
        if (StringUtils.hasText(jobId)) {
            sql.append(" AND job_id = ?");
            params.add(jobId);
        }
        sql.append(" ORDER BY check_time DESC LIMIT ?");
        params.add(limit);
        List<Map<String, Object>> rows;
        try {
            rows = resultJdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception e) {
            rows = List.of();
        }
        int totalCount = 0;
        int passCount = 0;
        int failCount = 0;
        int failedBatches = 0;
        double scoreSum = 0;
        for (Map<String, Object> row : rows) {
            totalCount += numOf(row.get("totalCount"));
            passCount += numOf(row.get("passCount"));
            failCount += numOf(row.get("failCount"));
            Object bp = row.get("batchPassed");
            boolean passed = true;
            if (bp instanceof Boolean b) {
                passed = b;
            } else if (bp instanceof Number n) {
                passed = n.intValue() != 0;
            }
            if (!passed) {
                failedBatches++;
            }
            Object sc = row.get("score");
            if (sc instanceof Number n) {
                scoreSum += n.doubleValue();
            }
        }
        double avgScore = rows.isEmpty() ? 0 : Math.round(scoreSum / rows.size() * 100.0) / 100.0;
        double passRate = totalCount > 0 ? Math.round(passCount * 10000.0 / totalCount) / 100.0 : 0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", demandId);
        out.put("jobId", jobId);
        out.put("batches", rows.size());
        out.put("totalCount", totalCount);
        out.put("passCount", passCount);
        out.put("failCount", failCount);
        out.put("passRate", passRate + "%");
        out.put("avgScore", avgScore);
        out.put("failedBatches", failedBatches);
        out.put("recent", rows);
        return out;
    }

    private Map<String, Object> alertOverview(Map<String, Object> args) {
        String handleStatus = argStr(args, "handleStatus");
        String level = argStr(args, "level");
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        StringBuilder sql = new StringBuilder("SELECT record_id AS recordId, rule_id AS ruleId, demand_id AS demandId, "
                + "job_id AS jobId, alert_time AS alertTime, level, content, handle_status AS handleStatus, "
                + "claimer_id AS claimerId FROM alert_record WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (StringUtils.hasText(handleStatus)) {
            sql.append(" AND handle_status = ?");
            params.add(handleStatus);
        }
        if (StringUtils.hasText(level)) {
            sql.append(" AND level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY alert_time DESC LIMIT ?");
        params.add(limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", bizJdbc.queryForList(sql.toString(), params.toArray()));
        out.put("byStatus", bizJdbc.queryForList("SELECT handle_status AS handleStatus, COUNT(*) AS cnt "
                + "FROM alert_record GROUP BY handle_status"));
        out.put("byLevel", bizJdbc.queryForList("SELECT level, COUNT(*) AS cnt FROM alert_record GROUP BY level"));
        return out;
    }

    private Map<String, Object> auditSummary(Map<String, Object> args) {
        String module = argStr(args, "module");
        int days = clamp(argInt(args, "days", 7), 1, 90);
        int limit = clamp(argInt(args, "limit", 20), 1, 100);
        StringBuilder sql = new StringBuilder("SELECT op_time AS opTime, user_id AS userId, username, module, action, "
                + "biz_id AS bizId, detail FROM audit_log WHERE op_time >= ?");
        List<Object> params = new ArrayList<>();
        params.add(Timestamp.valueOf(LocalDateTime.now().minusDays(days)));
        if (StringUtils.hasText(module)) {
            sql.append(" AND module = ?");
            params.add(module);
        }
        sql.append(" ORDER BY op_time DESC LIMIT ?");
        params.add(limit);
        List<Map<String, Object>> rows;
        try {
            rows = bizJdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception e) {
            rows = List.of();
        }
        Map<String, Object> byModule = new LinkedHashMap<>();
        Map<String, Object> byAction = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String m = String.valueOf(row.get("module"));
            String a = String.valueOf(row.get("action"));
            byModule.merge(m, 1, (x, y) -> ((Integer) x) + ((Integer) y));
            byAction.merge(a, 1, (x, y) -> ((Integer) x) + ((Integer) y));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("module", module);
        out.put("sampled", rows.size());
        out.put("byModule", byModule);
        out.put("byAction", byAction);
        out.put("recent", rows);
        return out;
    }

    private Map<String, Object> searchKnowledge(Map<String, Object> args) {
        String query = argStr(args, "query");
        String category = argStr(args, "category");
        String sourceType = argStr(args, "sourceType");
        int topK = clamp(argInt(args, "topK", 3), 1, 5);
        String q = query == null ? "" : query.trim();
        String qLower = q.toLowerCase(Locale.ROOT);
        String cacheKey = null;
        if (redisEnabled) {
            cacheKey = "sdp:agent:kb:v2:" + sha256Hex(q + "|" + (category == null ? "" : category)
                    + "|" + (sourceType == null ? "" : sourceType.toUpperCase(Locale.ROOT)) + "|" + topK);
            try {
                String cached = redisTemplate.opsForValue().get(cacheKey);
                if (StringUtils.hasText(cached)) {
                    Map<String, Object> hit = objectMapper.readValue(cached,
                            new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {
                            });
                    hit.put("cached", true);
                    return hit;
                }
            } catch (Exception e) {
                log.debug("agent kb cache read failed: {}", e.getMessage());
            }
        }
        String catFilter = category == null ? null : category.trim();
        String stTrim = sourceType == null ? null : sourceType.trim();
        String stLower = stTrim == null ? null : stTrim.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> scored = new ArrayList<>();
        for (String[] item : PLATFORM_KNOWLEDGE) {
            String title = item[0];
            String keywords = item[1];
            String content = item[2];
            String itemCategory = knowledgeCategory(title);
            if (StringUtils.hasText(catFilter) && !itemCategory.equals(catFilter)
                    && !itemCategory.contains(catFilter) && !catFilter.contains(itemCategory)) {
                continue;
            }
            String text = title + " " + keywords + " " + content;
            String lowerText = text.toLowerCase(Locale.ROOT);
            int score = 0;
            List<String> matched = new ArrayList<>();
            if (!qLower.isEmpty()) {
                for (int i = 0; i < qLower.length() - 1; i++) {
                    String gram = qLower.substring(i, i + 2).trim();
                    if (!gram.isEmpty() && lowerText.contains(gram)) {
                        score += 2;
                    }
                }
            }
            for (String kw : keywords.split(",")) {
                String k = kw.trim();
                if (!StringUtils.hasText(k)) {
                    continue;
                }
                if (qLower.contains(k.toLowerCase(Locale.ROOT))) {
                    score += 5;
                    if (qLower.equals(k.toLowerCase(Locale.ROOT))) {
                        score += 3;
                    }
                    matched.add(k);
                }
            }
            if (!q.isEmpty() && (title.contains(q) || q.contains(title))) {
                score += 6;
            }
            if (stLower != null && (lowerText.contains(stLower)
                    || title.toLowerCase(Locale.ROOT).contains(stLower))) {
                score += 6;
                matched.add(stTrim);
            }
            if (score > 0 || q.isEmpty()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("title", title);
                m.put("category", itemCategory);
                m.put("content", content);
                m.put("score", score);
                m.put("matched", matched.size() > 5 ? new ArrayList<>(matched.subList(0, 5)) : matched);
                scored.add(m);
            }
        }
        scored.sort((a, b) -> Integer.compare((Integer) b.get("score"), (Integer) a.get("score")));
        List<Map<String, Object>> top = scored.size() > topK ? new ArrayList<>(scored.subList(0, topK)) : scored;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", q);
        out.put("category", catFilter);
        out.put("sourceType", sourceType);
        out.put("items", top);
        out.put("cached", false);
        out.put("note", top.isEmpty()
                ? "知识库未命中，可换个关键词或去掉 category 过滤（可选分类：流程/权限/数据源/映射/任务/结果质量/告警/审批/审计合规/AI/集成/治理）"
                : "");
        if (cacheKey != null) {
            try {
                redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(out), Duration.ofSeconds(600));
            } catch (Exception e) {
                log.debug("agent kb cache write failed: {}", e.getMessage());
            }
        }
        return out;
    }

    private static final Map<String, String> KNOWLEDGE_CATEGORY = Map.ofEntries(
            Map.entry("采集主流程", "流程"),
            Map.entry("角色与权限", "权限"),
            Map.entry("数据源类型与配置", "数据源"),
            Map.entry("技术映射补全", "映射"),
            Map.entry("采集任务与调度", "任务"),
            Map.entry("采集结果与质量", "结果质量"),
            Map.entry("告警与监控", "告警"),
            Map.entry("审批中心", "审批"),
            Map.entry("审计与合规", "审计合规"),
            Map.entry("AI 助手能力与安全", "AI"),
            Map.entry("数据源样例字段", "数据源"),
            Map.entry("Webhook 结果订阅", "集成"),
            Map.entry("开放 API 接入与调试", "集成"),
            Map.entry("企业 SSO 接入", "集成"),
            Map.entry("血缘与影响分析", "治理"),
            Map.entry("质量规则与阈值", "治理"));

    private String knowledgeCategory(String title) {
        return KNOWLEDGE_CATEGORY.getOrDefault(title, "其他");
    }

    // ==================== 迭代三（M3）：审核者 AI 辅助（只读） ====================

    /** 审核上下文：按 bizType+bizId 汇总待审对象的详情、校验结果与风险点，不执行审批。 */
    private Map<String, Object> getApprovalDetail(Map<String, Object> args) {
        String bizType = requireArg(args, "bizType").toUpperCase(Locale.ROOT);
        String bizId = requireArg(args, "bizId");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bizType", bizType);
        out.put("bizId", bizId);
        List<String> riskPoints = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        String targetName = "待审对象";
        switch (bizType) {
            case "DEMAND" -> {
                out.put("demandId", bizId);
                List<Map<String, Object>> rows = bizJdbc.queryForList(
                        "SELECT demand_id AS demandId, demand_name AS demandName, status, owner_id AS ownerId, "
                                + "priority, auth_basis AS authBasis, usage_limit AS usageLimit, share_scope AS shareScope, "
                                + "cross_border AS crossBorder, cross_border_status AS crossBorderStatus, "
                                + "cross_border_note AS crossBorderNote, result_table_name AS resultTableName, "
                                + "field_list AS fieldList, version, source_id AS sourceId, source_type AS sourceType, "
                                + "create_time AS createTime, update_time AS updateTime "
                                + "FROM collect_demand WHERE demand_id = ? AND is_deleted = 0", bizId);
                if (rows.isEmpty()) {
                    throw BizException.notFound("需求不存在：" + bizId);
                }
                Map<String, Object> row = new LinkedHashMap<>(rows.get(0));
                List<Map<String, Object>> fields = parseObjectListLike(row.remove("fieldList"));
                row.put("fieldCount", fields.size());
                row.put("fields", fields.size() > 30 ? new ArrayList<>(fields.subList(0, 30)) : fields);
                out.put("demand", row);
                targetName = "需求「" + blankDash(strOf(row.get("demandName"))) + "」";
                DemandApi.Snapshot snap = demandApi.load(bizId);
                if (snap != null) {
                    List<DemandApi.Mapping> mappings = demandApi.mappings(snap.demandId(), snap.version());
                    List<String> missing = new ArrayList<>();
                    for (DemandApi.Mapping m : mappings) {
                        if (!StringUtils.hasText(m.sourceField()) && !StringUtils.hasText(m.defaultValue())) {
                            missing.add(m.resultField());
                        }
                    }
                    Map<String, Object> mappingCtx = new LinkedHashMap<>();
                    mappingCtx.put("mappingCount", mappings.size());
                    mappingCtx.put("mappingsComplete", !mappings.isEmpty() && missing.isEmpty());
                    mappingCtx.put("missingSourceFields", missing.size() > 20 ? new ArrayList<>(missing.subList(0, 20)) : missing);
                    out.put("mapping", mappingCtx);
                    if (!missing.isEmpty()) {
                        riskPoints.add("有 " + missing.size() + " 个字段未配置源字段/默认值（示例："
                                + String.join("、", missing.subList(0, Math.min(5, missing.size()))) + "）");
                    }
                }
                if (!StringUtils.hasText(strOf(row.get("authBasis")))) {
                    riskPoints.add("授权依据（authBasis）为空，不满足合规硬门禁");
                }
                if (isTrueFlag(row.get("crossBorder"))) {
                    String cs = strOf(row.get("crossBorderStatus"));
                    if (!"已通过".equals(cs)) {
                        riskPoints.add("需求涉及数据出境，出境安全评估状态为「" + (StringUtils.hasText(cs) ? cs : "未评估") + "」，需确认评估是否完成");
                    }
                }
                if (row.get("priority") instanceof Number p && p.intValue() >= 4) {
                    riskPoints.add("优先级较高（P" + p.intValue() + "），请核对时效与使用方");
                }
                int versionCount = countBiz("SELECT COUNT(*) FROM collect_demand_history WHERE demand_id = ?", bizId);
                out.put("versionCount", versionCount);
                out.put("approvalRecords", queryApprovalRecords("DEMAND", bizId));
                suggestions.add("核对字段清单（共 " + fields.size() + " 个）、授权依据、允许用途、共享范围与是否涉及数据出境是否一致");
                if (versionCount > 1) {
                    suggestions.add("需求存在多个历史版本，建议先用 get_demand_version_diff 对比版本差异");
                }
            }
            case "SCRIPT" -> {
                out.put("scriptId", bizId);
                List<Map<String, Object>> rows = bizJdbc.queryForList(
                        "SELECT s.script_id AS scriptId, s.demand_id AS demandId, d.demand_name AS demandName, s.name, "
                                + "s.language, s.version, s.status, s.owner_id AS ownerId, "
                                + "s.dependency_manifest AS dependencyManifest, s.params, s.network_whitelist AS networkWhitelist, "
                                + "s.timeout_ms AS timeoutMs, s.content_hash AS contentHash, "
                                + "s.last_check_status AS lastCheckStatus, s.last_check_hash AS lastCheckHash, "
                                + "s.last_check_summary AS lastCheckSummary, s.last_check_time AS lastCheckTime, "
                                + "LEFT(s.content, 600) AS contentPreview, CHAR_LENGTH(s.content) AS contentLength, "
                                + "s.create_time AS createTime, s.update_time AS updateTime "
                                + "FROM custom_script s LEFT JOIN collect_demand d ON d.demand_id = s.demand_id "
                                + "WHERE s.script_id = ?", bizId);
                if (rows.isEmpty()) {
                    throw BizException.notFound("脚本草案不存在：" + bizId);
                }
                Map<String, Object> row = new LinkedHashMap<>(rows.get(0));
                out.put("script", row);
                Object scriptContentHash = row.remove("contentHash");
                Object scriptCheckHash = row.remove("lastCheckHash");
                boolean scriptCheckFresh = scriptContentHash != null && scriptCheckHash != null
                        && String.valueOf(scriptCheckHash).equals(String.valueOf(scriptContentHash));
                String scriptCheckStatus = strOf(row.get("lastCheckStatus"));
                out.put("checkFresh", scriptCheckFresh);
                out.put("checkStatus", scriptCheckStatus);
                out.put("checkSummary", row.get("lastCheckSummary"));
                if (!StringUtils.hasText(scriptCheckStatus)) {
                    riskPoints.add("脚本尚未完成静态安全检查（无检查记录），无法通过提交/审批门禁，请到脚本工作台执行静态检查");
                } else if (!scriptCheckFresh) {
                    riskPoints.add("静态检查结果已过期（检查哈希与当前内容不一致），需重新检查后再提交审批");
                } else if (!"PASS".equals(scriptCheckStatus) && !"WARN".equals(scriptCheckStatus)) {
                    riskPoints.add("静态安全检查未通过（" + scriptCheckStatus + "），存在阻断问题，审批通过将被门禁拒绝");
                } else if ("WARN".equals(scriptCheckStatus)) {
                    suggestions.add("静态检查为 WARN（存在警告），请结合检查发现项确认风险");
                }
                targetName = "脚本草案「" + blankDash(strOf(row.get("name"))) + "」";
                if (StringUtils.hasText(strOf(row.get("demandId")))) {
                    out.put("demandId", row.get("demandId"));
                }
                if (!StringUtils.hasText(strOf(row.get("demandId")))) {
                    riskPoints.add("脚本未关联采集需求，无法核验采集口径与字段映射");
                }
                if (!StringUtils.hasText(strOf(row.get("dependencyManifest")))) {
                    riskPoints.add("未登记依赖清单（dependencyManifest），执行环境依赖可能不可控");
                }
                String content = strOf(row.get("contentPreview"));
                if (content != null) {
                    String lower = content.toLowerCase(Locale.ROOT);
                    if (lower.contains("password") || lower.contains("secret") || lower.contains("token")
                            || lower.contains("api_key")) {
                        riskPoints.add("脚本内容疑似包含凭据关键字（password/secret/token/api_key），需确认未硬编码敏感信息");
                    }
                }
                out.put("approvalRecords", queryApprovalRecords("SCRIPT", bizId));
                suggestions.add("核对脚本输出字段是否与需求字段清单一致、依赖是否在允许范围内、是否存在硬编码凭据与越权访问");
            }
            case "MAPPING" -> {
                out.put("draftId", bizId);
                List<Map<String, Object>> rows = bizJdbc.queryForList(
                        "SELECT m.draft_id AS draftId, m.demand_id AS demandId, d.demand_name AS demandName, "
                                + "m.trace_id AS traceId, m.items_json AS itemsJson, m.issue_count AS issueCount, "
                                + "m.status, m.submit_time AS submitTime, m.create_time AS createTime "
                                + "FROM agent_mapping_draft m LEFT JOIN collect_demand d ON d.demand_id = m.demand_id "
                                + "WHERE m.draft_id = ?", bizId);
                if (rows.isEmpty()) {
                    throw BizException.notFound("映射草稿不存在：" + bizId);
                }
                Map<String, Object> row = new LinkedHashMap<>(rows.get(0));
                List<Map<String, Object>> items = parseObjectListLike(row.remove("itemsJson"));
                row.put("itemCount", items.size());
                out.put("mappingDraft", row);
                targetName = "映射草案（需求 " + blankDash(strOf(row.get("demandName"))) + "）";
                if (StringUtils.hasText(strOf(row.get("demandId")))) {
                    out.put("demandId", row.get("demandId"));
                }
                out.put("items", items.size() > 30 ? new ArrayList<>(items.subList(0, 30)) : items);
                int issueCount = numOf(row.get("issueCount"));
                if (issueCount > 0) {
                    riskPoints.add("映射草稿存在 " + issueCount + " 个校验问题，建议逐项确认源字段/默认值/数据类型");
                }
                if (items.isEmpty()) {
                    riskPoints.add("映射草稿内容为空，无法审核");
                }
                out.put("approvalRecords", queryApprovalRecords("MAPPING", bizId));
                suggestions.add("核对每个字段的 sourceField/defaultValue/dataType 是否与数据源样例字段一致，tableKey 与结果表口径是否一致");
            }
            default -> throw BizException.badRequest("bizType 仅支持 DEMAND/SCRIPT/MAPPING");
        }
        out.put("riskPoints", riskPoints);
        out.put("suggestions", suggestions);
        StringBuilder opinion = new StringBuilder();
        if (riskPoints.isEmpty()) {
            opinion.append("经核查，").append(targetName).append("材料完整、未发现明显风险点，建议审核通过。");
        } else {
            opinion.append("经核查，").append(targetName).append("存在以下需关注事项：");
            int max = Math.min(5, riskPoints.size());
            for (int i = 0; i < max; i++) {
                opinion.append(i + 1).append(". ").append(riskPoints.get(i)).append("；");
            }
            if (riskPoints.size() > max) {
                opinion.append("等共 ").append(riskPoints.size()).append(" 项；");
            }
            opinion.append("请结合实际确认后决定通过或驳回。");
        }
        if (!suggestions.isEmpty()) {
            opinion.append("审核要点：").append(suggestions.get(0)).append("。");
        }
        out.put("opinionDraft", opinion.toString());
        out.put("note", "本工具只提供审核上下文、风险提示与审核意见草稿，不会执行审批；通过/驳回请在审批中心由审核者人工操作（可在审批弹窗点击「AI 审核建议」将草稿回填到审批意见）");
        return out;
    }

    /** 需求历史版本对比：基于 collect_demand_history 快照比对元数据/合规属性与字段清单变化。 */
    private Map<String, Object> getDemandVersionDiff(Map<String, Object> args) {
        String demandId = requireArg(args, "demandId");
        Integer fromReq = argIntOrNull(args, "fromVersion");
        Integer toReq = argIntOrNull(args, "toVersion");
        List<Map<String, Object>> rows;
        try {
            rows = bizJdbc.queryForList("SELECT history_id AS historyId, version, action, from_status AS fromStatus, "
                    + "to_status AS toStatus, remark, snapshot, operator_id AS operatorId, create_time AS createTime "
                    + "FROM collect_demand_history WHERE demand_id = ? ORDER BY version ASC, history_id ASC", demandId);
        } catch (Exception e) {
            rows = List.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", demandId);
        if (rows.isEmpty()) {
            CollectDemand demand = demandAppService.require(demandId);
            out.put("demandName", demand.getDemandName());
            out.put("versions", List.of());
            out.put("attributeChanges", List.of());
            out.put("fieldDiff", emptyFieldDiff());
            out.put("riskPoints", List.of());
            out.put("suggestions", List.of("该需求暂无历史版本快照，可在需求详情页查看当前字段与映射"));
            out.put("note", "无历史版本可供对比");
            return out;
        }
        Map<Integer, Map<String, Object>> latestByVersion = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            latestByVersion.put(numOf(row.get("version")), row);
        }
        List<Integer> versions = new ArrayList<>(latestByVersion.keySet());
        versions.sort(Integer::compareTo);
        int latestVersion = versions.get(versions.size() - 1);
        int toVersion = toReq == null ? latestVersion : toReq;
        int fromVersion;
        if (fromReq != null) {
            fromVersion = fromReq;
        } else {
            int idx = versions.indexOf(toVersion);
            fromVersion = idx > 0 ? versions.get(idx - 1) : versions.get(0);
        }
        if (!latestByVersion.containsKey(fromVersion) || !latestByVersion.containsKey(toVersion)) {
            throw BizException.badRequest("版本不存在，可用版本：" + versions);
        }
        Map<String, Object> fromRow = latestByVersion.get(fromVersion);
        Map<String, Object> toRow = latestByVersion.get(toVersion);
        Map<String, Object> fromSnap = parseJson(strOf(fromRow.get("snapshot")));
        Map<String, Object> toSnap = parseJson(strOf(toRow.get("snapshot")));
        out.put("demandName", toSnap.getOrDefault("demandName", fromSnap.get("demandName")));
        out.put("versions", versions);
        out.put("from", versionMeta(fromRow, fromVersion));
        out.put("to", versionMeta(toRow, toVersion));

        List<String> riskPoints = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        List<Map<String, Object>> attributeChanges = new ArrayList<>();
        addAttrChange(attributeChanges, fromSnap, toSnap, "demandName", "需求名称", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "resultTableName", "结果表名", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "status", "需求状态", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "priority", "优先级", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "authBasis", "授权依据", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "usageLimit", "允许用途", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "shareScope", "共享范围上限", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "crossBorder", "是否涉及数据出境", true);
        addAttrChange(attributeChanges, fromSnap, toSnap, "crossBorderStatus", "出境评估状态", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "sourceId", "关联数据源", false);
        addAttrChange(attributeChanges, fromSnap, toSnap, "sourceType", "数据源类型", false);

        String fromAuth = strOf(fromSnap.get("authBasis"));
        String toAuth = strOf(toSnap.get("authBasis"));
        if (!Objects.equals(trimToNull(fromAuth), trimToNull(toAuth))) {
            riskPoints.add("授权依据变更：" + blankDash(fromAuth) + " → " + blankDash(toAuth) + "，属于合规硬门禁变更，需重点核验");
        }
        Set<String> fromUsage = splitSet(strOf(fromSnap.get("usageLimit")));
        Set<String> toUsage = splitSet(strOf(toSnap.get("usageLimit")));
        if (!fromUsage.equals(toUsage)) {
            if (toUsage.isEmpty()) {
                riskPoints.add("允许用途由受限（" + String.join("、", fromUsage) + "）变为不限制，使用范围扩大");
            } else if (fromUsage.isEmpty()) {
                suggestions.add("允许用途由不限制收窄为：" + String.join("、", toUsage));
            } else {
                Set<String> addedUsage = new LinkedHashSet<>(toUsage);
                addedUsage.removeAll(fromUsage);
                Set<String> removedUsage = new LinkedHashSet<>(fromUsage);
                removedUsage.removeAll(toUsage);
                if (!addedUsage.isEmpty()) {
                    riskPoints.add("允许用途新增：" + String.join("、", addedUsage));
                }
                if (!removedUsage.isEmpty()) {
                    suggestions.add("允许用途移除：" + String.join("、", removedUsage));
                }
            }
        }
        String fromShare = strOf(fromSnap.get("shareScope"));
        String toShare = strOf(toSnap.get("shareScope"));
        if (!Objects.equals(fromShare, toShare)) {
            int fromRank = shareScopeRank(fromShare);
            int toRank = shareScopeRank(toShare);
            if (toRank > fromRank) {
                riskPoints.add("共享范围扩大：" + blankDash(fromShare) + " → " + blankDash(toShare) + "，请核验共享对象与审批依据");
            } else if (toRank >= 0 && fromRank >= 0) {
                suggestions.add("共享范围收窄：" + blankDash(fromShare) + " → " + blankDash(toShare));
            }
        }
        boolean fromCross = isTrueFlag(fromSnap.get("crossBorder"));
        boolean toCross = isTrueFlag(toSnap.get("crossBorder"));
        if (!fromCross && toCross) {
            riskPoints.add("变更后新增「涉及数据出境」，需补充出境安全评估（当前状态：" + blankDash(strOf(toSnap.get("crossBorderStatus"))) + "）");
        } else if (fromCross && !toCross) {
            suggestions.add("变更后不再涉及数据出境，可同步更新出境评估记录");
        }
        if (toCross && "未通过".equals(strOf(toSnap.get("crossBorderStatus")))) {
            riskPoints.add("出境安全评估状态为「未通过」，不得继续对外提供或出境");
        }
        if (fromSnap.get("priority") instanceof Number fp && toSnap.get("priority") instanceof Number tp
                && tp.intValue() < fp.intValue()) {
            riskPoints.add("优先级由 P" + fp.intValue() + " 提升为 P" + tp.intValue() + "（数值越小优先级越高），请确认排期与使用方");
        }

        Map<String, Map<String, Object>> fromFields = indexFields(parseObjectListLike(fromSnap.get("fieldList")));
        Map<String, Map<String, Object>> toFields = indexFields(parseObjectListLike(toSnap.get("fieldList")));
        List<Map<String, Object>> added = new ArrayList<>();
        List<Map<String, Object>> removed = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> e : toFields.entrySet()) {
            Map<String, Object> before = fromFields.get(e.getKey());
            if (before == null) {
                added.add(fieldBrief(e.getValue()));
                continue;
            }
            List<Map<String, Object>> changes = new ArrayList<>();
            collectFieldChange(changes, before, e.getValue(), "dataType", "数据类型", false);
            collectFieldChange(changes, before, e.getValue(), "bizMeaning", "业务含义", false);
            collectFieldChange(changes, before, e.getValue(), "isRequired", "是否必填", true);
            collectFieldChange(changes, before, e.getValue(), "validateRule", "校验规则", false);
            collectFieldChange(changes, before, e.getValue(), "transformRule", "转换规则", false);
            collectFieldChange(changes, before, e.getValue(), "defaultValue", "默认值", false);
            collectFieldChange(changes, before, e.getValue(), "sourceField", "源字段", false);
            if (!changes.isEmpty()) {
                Map<String, Object> ch = fieldBrief(e.getValue());
                ch.put("changes", changes);
                changed.add(ch);
            }
        }
        for (Map.Entry<String, Map<String, Object>> e : fromFields.entrySet()) {
            if (!toFields.containsKey(e.getKey())) {
                removed.add(fieldBrief(e.getValue()));
            }
        }
        Map<String, Object> fieldDiff = new LinkedHashMap<>();
        fieldDiff.put("fromCount", fromFields.size());
        fieldDiff.put("toCount", toFields.size());
        fieldDiff.put("added", added);
        fieldDiff.put("removed", removed);
        fieldDiff.put("changed", changed);
        out.put("fieldDiff", fieldDiff);
        if (!removed.isEmpty()) {
            riskPoints.add("删除字段 " + removed.size() + " 个：" + fieldNamesText(removed) + "，请确认下游使用与结果表兼容性");
        }
        if (!changed.isEmpty()) {
            riskPoints.add("字段定义变更 " + changed.size() + " 个（" + fieldNamesText(changed) + "），需确认下游口径与映射同步");
        }
        if (!added.isEmpty()) {
            suggestions.add("新增字段 " + added.size() + " 个（" + fieldNamesText(added) + "），审核通过后需由采集执行者补全技术映射");
        }
        out.put("attributeChanges", attributeChanges);
        out.put("riskPoints", riskPoints);
        out.put("suggestions", suggestions);
        out.put("note", "版本对比基于 collect_demand_history 历史快照，仅反映需求元数据与字段清单变化；技术映射/任务/质量变化请结合 get_demand_overview 判断");
        return out;
    }

    // ==================== 迭代三（M3）：需求提交者 AI 辅助（只读） ====================

    /**
     * 需求可行性评估与语义查重（只读）：校验需求名称/说明/授权依据/字段清单/用途/共享范围/出境声明等要素，
     * 按平台已有需求做名称 bigram Dice 相似度 + 字段重合查重，给出可行性等级、扣分项、查重候选与规范草稿。
     */
    private Map<String, Object> assessDemandFeasibility(Map<String, Object> args) {
        String demandName = argStr(args, "demandName");
        if (!StringUtils.hasText(demandName)) {
            throw BizException.badRequest("缺少参数：demandName");
        }
        String description = argStr(args, "description");
        if (description == null) {
            description = argStr(args, "descText");
        }
        String authBasis = argStr(args, "authBasis");
        String resultTableName = argStr(args, "resultTableName");
        String shareScope = argStr(args, "shareScope");
        boolean crossBorder = argBool(args, "crossBorder", false);
        Integer priority = argIntOrNull(args, "priority");
        List<String> usages = parseUsageLimitArg(args.get("usageLimit"));
        Object rawFields = args.get("fields");
        if (rawFields == null) {
            rawFields = args.get("fieldList");
        }
        List<Map<String, Object>> inputFields = new ArrayList<>();
        if (rawFields instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    inputFields.add(castMap(m));
                }
            }
        } else if (rawFields != null) {
            inputFields = parseObjectListLike(rawFields);
        }

        List<String> blockers = new ArrayList<>();
        List<String> cautions = new ArrayList<>();
        List<String> strengths = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        List<String> missingElements = new ArrayList<>();

        if (demandName.length() > 100) {
            blockers.add("需求名称超过 100 个字符");
        }
        if (demandName.length() < 4) {
            cautions.add("需求名称偏短，建议包含业务对象与用途，便于检索与查重");
        } else {
            strengths.add("已明确需求名称");
        }
        if (!StringUtils.hasText(authBasis)) {
            blockers.add("缺少授权依据（authBasis），不满足合规硬门禁");
            missingElements.add("授权依据（authBasis）");
        } else if (authBasis.length() > 64) {
            blockers.add("授权依据超过 64 个字符");
        } else {
            strengths.add("已提供授权依据");
        }
        if (!StringUtils.hasText(description)) {
            cautions.add("缺少需求说明，建议补充采集目的、使用方、更新频率与字段口径");
            missingElements.add("需求说明（description）");
        } else if (description.length() > 10000) {
            blockers.add("需求说明超过 10000 个字符");
        } else {
            strengths.add("已填写需求说明");
        }
        if (resultTableName != null && resultTableName.length() > 128) {
            blockers.add("结果表名描述超过 128 个字符");
        }
        int effPriority = priority == null ? 3 : priority;
        if (effPriority < 1 || effPriority > 5) {
            blockers.add("优先级范围应为 1-5（当前：" + effPriority + "）");
        } else if (effPriority >= 4) {
            cautions.add("优先级 P" + effPriority + " 较高，需确认时效与资源排期");
        }
        List<String> allowedUsage = List.of("内部分析", "报表统计", "模型训练", "对外服务", "二次交易");
        List<String> invalidUsage = new ArrayList<>();
        for (String u : usages) {
            if (!allowedUsage.contains(u)) {
                invalidUsage.add(u);
            }
        }
        if (!invalidUsage.isEmpty()) {
            blockers.add("允许用途包含不支持的值：" + String.join("、", invalidUsage)
                    + "（可选：内部分析/报表统计/模型训练/对外服务/二次交易）");
        } else if (usages.isEmpty()) {
            cautions.add("未填写允许用途（usageLimit），若后续导出/共享将按不限制处理，建议明确用途");
        } else if (usages.contains("对外服务") || usages.contains("二次交易")) {
            cautions.add("允许用途包含「" + (usages.contains("二次交易") ? "二次交易" : "对外服务")
                    + "」，合规风险较高，需确认授权依据与脱敏要求");
        } else {
            strengths.add("已明确允许用途");
        }
        List<String> allowedScopes = List.of("仅本人", "部门内", "跨部门", "对外共享");
        if (StringUtils.hasText(shareScope)) {
            if (!allowedScopes.contains(shareScope)) {
                cautions.add("共享范围取值不在标准范围（仅本人/部门内/跨部门/对外共享）：" + shareScope);
            } else if ("对外共享".equals(shareScope)) {
                cautions.add("共享范围为「对外共享」，需确认对外共享审批与脱敏要求");
            } else {
                strengths.add("共享范围明确（" + shareScope + "）");
            }
        } else {
            missingElements.add("共享范围（shareScope，默认部门内）");
        }
        if (crossBorder) {
            cautions.add("涉及数据出境：需先完成出境安全评估（crossBorderStatus=已通过），未通过前不得对外提供或出境");
            strengths.add("已声明数据出境属性");
        }

        // 字段清单校验与规范归一
        List<Map<String, Object>> normalizedFields = new ArrayList<>();
        List<String> fieldIssues = new ArrayList<>();
        Set<String> seenFields = new LinkedHashSet<>();
        Set<String> tableKeys = new LinkedHashSet<>();
        boolean hasBlankTableKey = false;
        int missingRule = 0;
        int fieldCount = inputFields.size();
        if (fieldCount == 0) {
            blockers.add("字段清单为空（fields），无法评估采集范围");
            missingElements.add("字段清单（fields）");
        } else if (fieldCount > MAX_CREATE_DEMAND_FIELDS) {
            blockers.add("字段数量超过上限 " + MAX_CREATE_DEMAND_FIELDS + " 个（当前 " + fieldCount + " 个）");
        }
        int idx = 0;
        for (Map<String, Object> raw : inputFields) {
            idx++;
            String resultField = argStr(raw, "resultField");
            if (resultField == null) {
                blockers.add("字段清单第 " + idx + " 项缺少 resultField");
                continue;
            }
            if (resultField.length() > 255) {
                blockers.add("字段「" + resultField + "」超过 255 个字符");
            }
            String tableKey = DemandApi.normalizeTableKey(argStr(raw, "tableKey"));
            if (!tableKey.isEmpty() && !tableKey.matches("[A-Za-z0-9_]{1,40}")) {
                blockers.add("字段「" + resultField + "」的 tableKey 不合法（仅字母/数字/下划线，长度≤40）：" + tableKey);
            }
            if (tableKey.isEmpty()) {
                hasBlankTableKey = true;
            } else {
                tableKeys.add(tableKey);
            }
            String dedupeKey = tableKey.toLowerCase(Locale.ROOT) + "::" + resultField.toLowerCase(Locale.ROOT);
            if (!seenFields.add(dedupeKey)) {
                blockers.add("字段重复：" + (tableKey.isEmpty() ? resultField : tableKey + "." + resultField));
            }
            String rawDataType = argStr(raw, "dataType");
            String dataType = normalizeDataType(rawDataType);
            if (!ALLOWED_DATA_TYPES.contains(dataType)) {
                blockers.add("字段「" + resultField + "」数据类型不支持：" + dataType + "（允许：字符串/整型/浮点/日期/布尔）");
                dataType = "字符串";
            }
            String sourceField = argStr(raw, "sourceField");
            String transformRule = argStr(raw, "transformRule");
            String validateRule = argStr(raw, "validateRule");
            String defaultValue = argStr(raw, "defaultValue");
            String bizMeaning = argStr(raw, "bizMeaning");
            if (sourceField != null && sourceField.length() > 128) {
                blockers.add("字段「" + resultField + "」源字段超过 128 个字符");
            }
            if (transformRule != null && transformRule.length() > 255) {
                blockers.add("字段「" + resultField + "」转换规则超过 255 个字符");
            }
            if (validateRule != null && validateRule.length() > 255) {
                blockers.add("字段「" + resultField + "」校验规则超过 255 个字符");
            }
            if (defaultValue != null && defaultValue.length() > 255) {
                blockers.add("字段「" + resultField + "」默认值超过 255 个字符");
            }
            if (bizMeaning != null && bizMeaning.length() > 255) {
                blockers.add("字段「" + resultField + "」业务含义超过 255 个字符");
            }
            if (rawDataType != null && !rawDataType.equals(dataType)) {
                fieldIssues.add("字段「" + resultField + "」数据类型「" + rawDataType + "」已归一为「" + dataType + "」");
            }
            if (!StringUtils.hasText(validateRule) && !StringUtils.hasText(transformRule)) {
                missingRule++;
            }
            Map<String, Object> nf = new LinkedHashMap<>();
            nf.put("tableKey", tableKey);
            nf.put("resultField", resultField);
            nf.put("dataType", dataType);
            if (sourceField != null) {
                nf.put("sourceField", sourceField);
            }
            if (transformRule != null) {
                nf.put("transformRule", transformRule);
            }
            if (validateRule != null) {
                nf.put("validateRule", validateRule);
            }
            if (defaultValue != null) {
                nf.put("defaultValue", defaultValue);
            }
            nf.put("isRequired", isTrueFlag(raw.containsKey("isRequired") ? raw.get("isRequired") : raw.get("required")));
            // 业务含义为空时默认取目标字段
            nf.put("bizMeaning", StringUtils.hasText(bizMeaning) ? bizMeaning.trim() : resultField);
            normalizedFields.add(nf);
        }
        if (!tableKeys.isEmpty() && hasBlankTableKey) {
            blockers.add("多结果表场景下每个字段都必须填写 tableKey（结果表名）");
        }
        if (tableKeys.size() > 1) {
            strengths.add("已按多结果表拆分字段（" + String.join("、", tableKeys) + "）");
        } else if (fieldCount > 0 && tableKeys.size() == 1) {
            fieldIssues.add("全部字段使用同一 tableKey（" + tableKeys.iterator().next() + "），若为单表可留空 tableKey");
        }
        if (fieldCount > 0 && missingRule == fieldCount) {
            suggestions.add("字段均未配置校验规则/转换规则（validateRule/transformRule），建议对关键字段补充完整性/格式校验");
        }

        // 语义查重：与平台已有需求比对名称相似度、字段重合与结果表名
        List<Map<String, Object>> candidates = new ArrayList<>();
        Set<String> inputFieldSet = new LinkedHashSet<>();
        for (Map<String, Object> f : normalizedFields) {
            String rf = strOf(f.get("resultField"));
            if (StringUtils.hasText(rf)) {
                inputFieldSet.add(rf.toLowerCase(Locale.ROOT));
            }
        }
        try {
            List<Map<String, Object>> existing = bizJdbc.queryForList(
                    "SELECT demand_id AS demandId, demand_name AS demandName, status, field_list AS fieldList, "
                            + "result_table_name AS resultTableName, owner_name AS ownerName, create_time AS createTime "
                            + "FROM collect_demand WHERE is_deleted = 0 ORDER BY create_time DESC LIMIT 500");
            for (Map<String, Object> d : existing) {
                String otherName = strOf(d.get("demandName"));
                double nameSim = bigramDice(demandName, otherName);
                List<Map<String, Object>> otherFields = parseObjectListLike(d.get("fieldList"));
                Set<String> otherFieldSet = new LinkedHashSet<>();
                for (Map<String, Object> f : otherFields) {
                    String rf = strOf(f.get("resultField"));
                    if (StringUtils.hasText(rf)) {
                        otherFieldSet.add(rf.toLowerCase(Locale.ROOT));
                    }
                }
                int overlap = 0;
                for (String f : inputFieldSet) {
                    if (otherFieldSet.contains(f)) {
                        overlap++;
                    }
                }
                double fieldSim = inputFieldSet.isEmpty() || otherFieldSet.isEmpty()
                        ? 0.0 : (double) overlap / inputFieldSet.size();
                boolean sameTable = StringUtils.hasText(resultTableName)
                        && resultTableName.equalsIgnoreCase(strOf(d.get("resultTableName")));
                boolean contain = StringUtils.hasText(otherName)
                        && (otherName.contains(demandName) || demandName.contains(otherName));
                double score = Math.max(nameSim, nameSim * 0.6 + fieldSim * 0.4);
                if (contain && score < 0.8) {
                    score = 0.8;
                }
                if (sameTable && score < 0.75) {
                    score = 0.75;
                }
                if (score >= 0.35 || (sameTable && StringUtils.hasText(resultTableName)) || overlap >= 2) {
                    List<String> reasons = new ArrayList<>();
                    if (nameSim >= 0.35) {
                        reasons.add("名称相似度 " + Math.round(nameSim * 100) + "%");
                    }
                    if (contain) {
                        reasons.add("名称互相包含");
                    }
                    if (overlap > 0) {
                        reasons.add("字段重合 " + overlap + "/" + inputFieldSet.size());
                    }
                    if (sameTable) {
                        reasons.add("结果表名相同：" + resultTableName);
                    }
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("demandId", d.get("demandId"));
                    c.put("demandName", otherName);
                    c.put("status", d.get("status"));
                    c.put("ownerName", d.get("ownerName"));
                    c.put("createTime", d.get("createTime"));
                    c.put("similarity", Math.round(score * 10000) / 100.0);
                    c.put("reasons", reasons);
                    candidates.add(c);
                }
            }
        } catch (Exception e) {
            log.warn("需求查重查询失败: {}", e.getMessage());
        }
        candidates.sort((a, b) -> Double.compare((Double) b.get("similarity"), (Double) a.get("similarity")));
        List<Map<String, Object>> topCandidates = candidates.size() > 5
                ? new ArrayList<>(candidates.subList(0, 5)) : candidates;
        if (!topCandidates.isEmpty() && ((Double) topCandidates.get(0).get("similarity")) >= 60) {
            Map<String, Object> top = topCandidates.get(0);
            cautions.add("发现高相似需求「" + top.get("demandName") + "」（" + top.get("demandId")
                    + "，相似度 " + top.get("similarity") + "%），建议确认是否可复用或补充差异说明");
        }

        // 可行性评分：基础 100 分，阻塞项每项 -15，注意事项每项 -3
        int score = 100 - blockers.size() * 15 - cautions.size() * 3;
        score = Math.max(0, Math.min(100, score));
        String level = blockers.isEmpty() ? (score >= 85 ? "可行" : "有条件可行") : "不可行";
        if (blockers.isEmpty() && cautions.isEmpty()) {
            suggestions.add("需求要素完整，可直接调用 create_demand 创建（高危，需人工二次确认）");
        } else {
            suggestions.add("先补齐 blockers/missingElements 中的必填项，再与用户确认后调用 create_demand");
        }
        if (!topCandidates.isEmpty()) {
            suggestions.add("可调用 get_demand_overview 查看相似需求详情，判断是复用、扩展还是新建");
        }
        if (crossBorder) {
            suggestions.add("涉及数据出境时需在需求详情/合规管理完成出境安全评估并维护 crossBorderStatus");
        }

        Map<String, Object> feasibility = new LinkedHashMap<>();
        feasibility.put("level", level);
        feasibility.put("score", score);
        feasibility.put("blockers", blockers);
        feasibility.put("cautions", cautions);
        feasibility.put("strengths", strengths);
        feasibility.put("suggestions", suggestions);

        Map<String, Object> fieldInsights = new LinkedHashMap<>();
        fieldInsights.put("total", fieldCount);
        fieldInsights.put("tableKeys", new ArrayList<>(tableKeys));
        fieldInsights.put("issues", fieldIssues);
        fieldInsights.put("normalizedFields", normalizedFields.size() > 50
                ? new ArrayList<>(normalizedFields.subList(0, 50)) : normalizedFields);

        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("demandName", demandName);
        if (description != null) {
            draft.put("description", description);
        }
        if (resultTableName != null) {
            draft.put("resultTableName", resultTableName);
        }
        if (authBasis != null) {
            draft.put("authBasis", authBasis);
        }
        draft.put("priority", effPriority);
        if (!usages.isEmpty()) {
            draft.put("usageLimit", usages);
        }
        if (shareScope != null) {
            draft.put("shareScope", shareScope);
        }
        draft.put("crossBorder", crossBorder);
        draft.put("fields", normalizedFields.size() > 50
                ? new ArrayList<>(normalizedFields.subList(0, 50)) : normalizedFields);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandName", demandName);
        out.put("feasibility", feasibility);
        out.put("duplicateCandidates", topCandidates);
        out.put("fieldInsights", fieldInsights);
        out.put("missingElements", missingElements);
        out.put("draft", draft);
        out.put("note", "可行性评估基于需求要素完整性、字段规范、合规硬门禁与平台已有需求查重，仅供参考；本工具只读，不会创建需求，确认后可用 create_demand 创建（高危需二次确认）");
        return out;
    }

    /** 名称相似度：去空白/标点后按字符 bigram 的 Dice 系数（0~1）。 */
    private double bigramDice(String a, String b) {
        if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) {
            return 0.0;
        }
        String sa = normalizeForSimilarity(a);
        String sb = normalizeForSimilarity(b);
        if (sa.isEmpty() || sb.isEmpty()) {
            return 0.0;
        }
        if (sa.equals(sb)) {
            return 1.0;
        }
        if (sa.length() < 2 || sb.length() < 2) {
            return sa.contains(sb) || sb.contains(sa) ? 0.8 : 0.0;
        }
        Map<String, Integer> ga = bigramCounts(sa);
        Map<String, Integer> gb = bigramCounts(sb);
        int overlap = 0;
        for (Map.Entry<String, Integer> e : ga.entrySet()) {
            Integer other = gb.get(e.getKey());
            if (other != null) {
                overlap += Math.min(e.getValue(), other);
            }
        }
        int total = (sa.length() - 1) + (sb.length() - 1);
        return total == 0 ? 0.0 : (2.0 * overlap) / total;
    }

    private String normalizeForSimilarity(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}，。、；：？！（）【】《》“”‘’]", "");
    }

    private Map<String, Integer> bigramCounts(String text) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < text.length() - 1; i++) {
            String gram = text.substring(i, i + 2);
            counts.merge(gram, 1, Integer::sum);
        }
        return counts;
    }

    private Map<String, Object> versionMeta(Map<String, Object> row, int version) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", version);
        m.put("action", row.get("action"));
        m.put("fromStatus", row.get("fromStatus"));
        m.put("toStatus", row.get("toStatus"));
        m.put("remark", row.get("remark"));
        m.put("operatorId", row.get("operatorId"));
        m.put("time", row.get("createTime"));
        return m;
    }

    private void addAttrChange(List<Map<String, Object>> changes, Map<String, Object> from, Map<String, Object> to,
                               String key, String label, boolean flag) {
        String f = formatAttr(from.get(key), flag);
        String t = formatAttr(to.get(key), flag);
        if (!Objects.equals(f, t)) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("field", key);
            c.put("label", label);
            c.put("from", f.isEmpty() ? "（空）" : f);
            c.put("to", t.isEmpty() ? "（空）" : t);
            changes.add(c);
        }
    }

    private String formatAttr(Object v, boolean flag) {
        if (v == null) {
            return "";
        }
        if (flag) {
            return isTrueFlag(v) ? "是" : "否";
        }
        String s = String.valueOf(v).trim();
        return "null".equalsIgnoreCase(s) ? "" : s;
    }

    private Map<String, Map<String, Object>> indexFields(List<Map<String, Object>> fields) {
        Map<String, Map<String, Object>> indexed = new LinkedHashMap<>();
        for (Map<String, Object> f : fields) {
            String key = fieldKey(f);
            if (!key.isEmpty()) {
                indexed.put(key, f);
            }
        }
        return indexed;
    }

    private String fieldKey(Map<String, Object> field) {
        String tableKey = field.get("tableKey") == null ? "" : String.valueOf(field.get("tableKey")).trim();
        String resultField = field.get("resultField") == null ? "" : String.valueOf(field.get("resultField")).trim();
        return tableKey.isEmpty() ? resultField : tableKey + "." + resultField;
    }

    private Map<String, Object> fieldBrief(Map<String, Object> field) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("field", fieldKey(field));
        m.put("tableKey", field.get("tableKey"));
        m.put("resultField", field.get("resultField"));
        m.put("dataType", field.get("dataType"));
        m.put("isRequired", isTrueFlag(field.get("isRequired")));
        m.put("bizMeaning", field.get("bizMeaning"));
        return m;
    }

    private void collectFieldChange(List<Map<String, Object>> changes, Map<String, Object> before,
                                    Map<String, Object> after, String key, String label, boolean flag) {
        String f = formatAttr(before.get(key), flag);
        String t = formatAttr(after.get(key), flag);
        if (!Objects.equals(f, t)) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("field", key);
            c.put("label", label);
            c.put("from", f.isEmpty() ? "（空）" : f);
            c.put("to", t.isEmpty() ? "（空）" : t);
            changes.add(c);
        }
    }

    private String fieldNamesText(List<Map<String, Object>> fields) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < fields.size() && i < 8; i++) {
            names.add(String.valueOf(fields.get(i).get("field")));
        }
        String text = String.join("、", names);
        return fields.size() > 8 ? text + " 等 " + fields.size() + " 个" : text;
    }

    private Set<String> splitSet(String csv) {
        Set<String> set = new LinkedHashSet<>();
        if (!StringUtils.hasText(csv)) {
            return set;
        }
        for (String part : csv.split("[,，]")) {
            String t = part.trim();
            if (!t.isEmpty()) {
                set.add(t);
            }
        }
        return set;
    }

    private int shareScopeRank(String scope) {
        return switch (scope == null ? "" : scope.trim()) {
            case "仅本人" -> 0;
            case "部门内" -> 1;
            case "跨部门" -> 2;
            case "对外共享" -> 3;
            default -> -1;
        };
    }

    private String blankDash(String s) {
        return StringUtils.hasText(s) ? s : "（空）";
    }

    private Map<String, Object> emptyFieldDiff() {
        Map<String, Object> fd = new LinkedHashMap<>();
        fd.put("fromCount", 0);
        fd.put("toCount", 0);
        fd.put("added", List.of());
        fd.put("removed", List.of());
        fd.put("changed", List.of());
        return fd;
    }

    private List<Map<String, Object>> parseObjectListLike(Object raw) {
        if (raw == null) {
            return new ArrayList<>();
        }
        try {
            if (raw instanceof String s) {
                if (!StringUtils.hasText(s)) {
                    return new ArrayList<>();
                }
                List<Map<String, Object>> parsed = objectMapper.readValue(s,
                        new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {
                        });
                return parsed == null ? new ArrayList<>() : parsed;
            }
            if (raw instanceof List<?> list) {
                List<Map<String, Object>> out = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m) {
                        out.add(castMap(m));
                    }
                }
                return out;
            }
        } catch (Exception e) {
            log.warn("解析 JSON 列表失败: {}", e.getMessage());
        }
        return new ArrayList<>();
    }

    private String strOf(Object v) {
        return v == null ? null : String.valueOf(v).trim();
    }

    private boolean isTrueFlag(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.intValue() != 0;
        }
        String s = strOf(v);
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private List<Map<String, Object>> queryApprovalRecords(String bizType, String bizId) {
        try {
            return bizJdbc.queryForList("SELECT action, opinion, approver_id AS approverId, approver_name AS approverName, "
                    + "high_risk_confirm AS highRiskConfirm, op_time AS opTime FROM approval_record "
                    + "WHERE biz_type = ? AND biz_id = ? ORDER BY op_time DESC LIMIT 10", bizType, bizId);
        } catch (Exception e) {
            return List.of();
        }
    }

    // ==================== 迭代三（M3）：治理者 AI 辅助（只读） ====================

    /** 质量根因分析：聚合失败批次的 rule_detail、执行错误、质量规则与告警，给出可定位的根因线索。 */
    private Map<String, Object> qualityRootCause(Map<String, Object> args) {
        String demandId = argStr(args, "demandId");
        String jobId = argStr(args, "jobId");
        int limit = clamp(argInt(args, "limit", 5), 1, 20);
        StringBuilder sql = new StringBuilder("SELECT demand_id AS demandId, job_id AS jobId, batch_no AS batchNo, "
                + "total_count AS totalCount, pass_count AS passCount, fail_count AS failCount, score, "
                + "batch_passed AS batchPassed, isolate_status AS isolateStatus, rule_detail AS ruleDetail, "
                + "check_time AS checkTime FROM quality_result WHERE (batch_passed = 0 OR fail_count > 0)");
        List<Object> params = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id = ?");
            params.add(demandId);
        }
        if (StringUtils.hasText(jobId)) {
            sql.append(" AND job_id = ?");
            params.add(jobId);
        }
        sql.append(" ORDER BY check_time DESC LIMIT ?");
        params.add(limit);
        List<Map<String, Object>> failedRows;
        try {
            failedRows = resultJdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception e) {
            failedRows = new ArrayList<>();
        }
        List<String> causes = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        List<Map<String, Object>> batches = new ArrayList<>();
        Map<String, Map<String, Object>> byDemand = new LinkedHashMap<>();
        int totalFail = 0;
        for (Map<String, Object> row : failedRows) {
            String dId = strOf(row.get("demandId"));
            int fail = numOf(row.get("failCount"));
            int total = numOf(row.get("totalCount"));
            totalFail += fail;
            Map<String, Object> agg = byDemand.computeIfAbsent(dId == null ? "-" : dId, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("demandId", k);
                m.put("failedBatches", 0);
                m.put("failCount", 0);
                m.put("lowestScore", null);
                return m;
            });
            agg.put("failedBatches", ((Integer) agg.get("failedBatches")) + 1);
            agg.put("failCount", ((Integer) agg.get("failCount")) + fail);
            if (row.get("score") instanceof Number sn) {
                Object low = agg.get("lowestScore");
                if (low == null || sn.doubleValue() < ((Number) low).doubleValue()) {
                    agg.put("lowestScore", sn.doubleValue());
                }
            }
            Map<String, Object> detail = parseJson(strOf(row.get("ruleDetail")));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("demandId", dId);
            item.put("jobId", row.get("jobId"));
            item.put("batchNo", row.get("batchNo"));
            item.put("totalCount", total);
            item.put("passCount", numOf(row.get("passCount")));
            item.put("failCount", fail);
            item.put("score", row.get("score"));
            item.put("threshold", detail.get("threshold"));
            item.put("batchPassed", isTrueFlag(row.get("batchPassed")));
            item.put("isolateStatus", row.get("isolateStatus"));
            item.put("checkTime", row.get("checkTime"));
            List<Map<String, Object>> tables = new ArrayList<>();
            Object tablesObj = detail.get("tables");
            if (tablesObj instanceof List<?> list) {
                for (Object o : list) {
                    if (!(o instanceof Map<?, ?> tm)) {
                        continue;
                    }
                    Map<String, Object> casted = castMap(tm);
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("tableKey", casted.get("tableKey"));
                    t.put("tableName", casted.get("tableName"));
                    t.put("displayName", casted.get("displayName"));
                    t.put("total", casted.get("total"));
                    t.put("pass", casted.get("pass"));
                    t.put("fail", casted.get("fail"));
                    if (casted.get("error") != null) {
                        t.put("error", truncateText(strOf(casted.get("error")), 160));
                    }
                    tables.add(t);
                    int tf = numOf(casted.get("fail"));
                    int tt = numOf(casted.get("total"));
                    if (tt > 0 && tf > 0 && (double) tf / tt >= 0.2) {
                        String tName = StringUtils.hasText(strOf(casted.get("displayName")))
                                ? strOf(casted.get("displayName")) : strOf(casted.get("tableName"));
                        addUnique(causes, "批次 " + row.get("batchNo") + " 结果表「" + tName + "」异常行 " + tf + "/" + tt);
                    }
                    if (casted.get("error") != null) {
                        addUnique(causes, "结果表 " + casted.get("tableName") + " 质量复算统计异常：" + casted.get("error"));
                    }
                }
            }
            item.put("tables", tables);
            batches.add(item);
            if (detail.get("threshold") instanceof Number tn && row.get("score") instanceof Number sn
                    && sn.doubleValue() < tn.doubleValue()) {
                addUnique(causes, "批次 " + row.get("batchNo") + " 得分 " + sn.doubleValue() + " 低于阈值 " + tn.doubleValue());
            }
        }
        // 关联执行错误
        List<Map<String, Object>> executionErrors = new ArrayList<>();
        try {
            StringBuilder esql = new StringBuilder("SELECT job_id AS jobId, demand_id AS demandId, batch_no AS batchNo, "
                    + "start_time AS startTime, exec_status AS execStatus, error_msg AS errorMsg FROM job_exec_log "
                    + "WHERE (exec_status = '失败' OR (error_msg IS NOT NULL AND error_msg <> ''))");
            List<Object> eparams = new ArrayList<>();
            if (StringUtils.hasText(demandId)) {
                esql.append(" AND demand_id = ?");
                eparams.add(demandId);
            }
            if (StringUtils.hasText(jobId)) {
                esql.append(" AND job_id = ?");
                eparams.add(jobId);
            }
            esql.append(" ORDER BY start_time DESC LIMIT 5");
            List<Map<String, Object>> errRows = resultJdbc.queryForList(esql.toString(), eparams.toArray());
            for (Map<String, Object> er : errRows) {
                Map<String, Object> e = new LinkedHashMap<>(er);
                e.put("errorMsg", truncateText(strOf(er.get("errorMsg")), 240));
                executionErrors.add(e);
            }
        } catch (Exception ignored) {
            // 执行日志查询失败不阻断根因分析
        }
        if (!executionErrors.isEmpty()) {
            addUnique(causes, "最近存在 " + executionErrors.size() + " 条任务执行失败/错误记录，优先排查执行日志 errorMsg");
        }
        // 关联质量规则
        List<Map<String, Object>> rules = new ArrayList<>();
        try {
            if (StringUtils.hasText(demandId)) {
                rules = bizJdbc.queryForList("SELECT rule_id AS ruleId, demand_id AS demandId, field_name AS fieldName, "
                        + "rule_type AS ruleType, rule_expr AS ruleExpr, action, weight, status, create_time AS createTime "
                        + "FROM quality_rule WHERE demand_id IS NULL OR demand_id = ? "
                        + "ORDER BY create_time DESC LIMIT 30", demandId);
            } else {
                rules = bizJdbc.queryForList("SELECT rule_id AS ruleId, field_name AS fieldName, rule_type AS ruleType, "
                        + "rule_expr AS ruleExpr, action, weight, status FROM quality_rule "
                        + "WHERE demand_id IS NULL ORDER BY create_time DESC LIMIT 20");
            }
        } catch (Exception ignored) {
            // 规则查询失败不阻断根因分析
        }
        int disabledRules = 0;
        int enabledFieldRules = 0;
        for (Map<String, Object> r : rules) {
            if ("停用".equals(strOf(r.get("status")))) {
                disabledRules++;
            } else if (StringUtils.hasText(strOf(r.get("fieldName")))) {
                enabledFieldRules++;
            }
        }
        // 关联告警
        List<Map<String, Object>> alerts = new ArrayList<>();
        try {
            StringBuilder asql = new StringBuilder("SELECT record_id AS recordId, rule_id AS ruleId, demand_id AS demandId, "
                    + "job_id AS jobId, level, content, handle_status AS handleStatus, alert_time AS alertTime "
                    + "FROM alert_record WHERE 1=1");
            List<Object> aparams = new ArrayList<>();
            if (StringUtils.hasText(demandId)) {
                asql.append(" AND demand_id = ?");
                aparams.add(demandId);
            }
            if (StringUtils.hasText(jobId)) {
                asql.append(" AND job_id = ?");
                aparams.add(jobId);
            }
            asql.append(" ORDER BY alert_time DESC LIMIT 5");
            alerts = bizJdbc.queryForList(asql.toString(), aparams.toArray());
        } catch (Exception ignored) {
            // 告警查询失败不阻断根因分析
        }
        if (!alerts.isEmpty()) {
            addUnique(causes, "关联告警 " + alerts.size() + " 条（最近：" + truncateText(strOf(alerts.get(0).get("content")), 80) + "）");
        }
        List<Map<String, Object>> fieldClues = buildQualityFieldClues(demandId, batches);
        if (!fieldClues.isEmpty()) {
            List<String> focus = new ArrayList<>();
            for (int i = 0; i < Math.min(5, fieldClues.size()); i++) {
                focus.add(strOf(fieldClues.get(i).get("field")));
            }
            addUnique(causes, "字段级线索 " + fieldClues.size() + " 条，重点字段：" + String.join("、", focus)
                    + "（结合 validateRule/transformRule/字段级质量规则排查）");
            suggestions.add("优先核对 fieldClues 中字段的校验规则、转换规则与源字段映射，确认异常行集中在哪些字段后再复算或重跑");
        }
        if (batches.isEmpty()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("demandId", demandId);
            out.put("jobId", jobId);
            out.put("failedBatchCount", 0);
            out.put("totalFailCount", 0);
            out.put("byDemand", List.of());
            out.put("batches", List.of());
            out.put("executionErrors", executionErrors);
            out.put("rules", rules);
            out.put("alerts", alerts);
            out.put("fieldClues", fieldClues);
            out.put("causes", List.of());
            out.put("suggestions", List.of("未查询到失败批次（batch_passed=0 或 fail_count>0）"
                    + (StringUtils.hasText(demandId) ? "，该需求当前质量正常" : "") + "，可用 quality_overview 查看整体质量分布"));
            out.put("note", "未发现需要根因分析的失败批次");
            return out;
        }
        if (!StringUtils.hasText(demandId)) {
            if (disabledRules > 0) {
                addUnique(causes, "存在 " + disabledRules + " 条停用的质量规则，可能无法及时发现异常");
            }
        } else if (rules.isEmpty()) {
            addUnique(causes, "未查询到该需求的质量规则配置，字段级问题定位能力有限（quality_result 为行级统计）");
            suggestions.add("在质量治理页为该需求补充字段级完整性/有效性等质量规则，便于后续批次定位异常字段");
        } else {
            if (disabledRules > 0) {
                addUnique(causes, "已有 " + disabledRules + " 条质量规则处于停用状态，可能无法及时发现异常");
            }
            if (enabledFieldRules == 0) {
                addUnique(causes, "当前启用规则中没有字段级规则，异常字段定位需结合结果表与人工排查");
            }
        }
        suggestions.add("前往质量治理页（/governance/quality）查看对应需求批次与复算明细（rule_detail），必要时执行复算并隔离异常批次");
        suggestions.add("若异常行集中在特定结果表/字段，检查字段映射（源字段/转换规则/校验规则/数据类型）与源数据质量后再重跑任务");
        if (!executionErrors.isEmpty()) {
            suggestions.add("先按执行日志 errorMsg 修复任务失败原因，再手动触发重跑并关注新批次质量");
        }
        if (!alerts.isEmpty()) {
            suggestions.add("在监控告警页（/monitor/alerts）认领并关闭相关告警，避免重复告警刷屏");
        }
        suggestions.add("AI 只做只读分析，不会修改批次隔离状态、质量规则或重跑任务；相关操作请在对应页面由具备权限的人员执行");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", demandId);
        out.put("jobId", jobId);
        out.put("failedBatchCount", batches.size());
        out.put("totalFailCount", totalFail);
        out.put("byDemand", new ArrayList<>(byDemand.values()));
        out.put("batches", batches);
        out.put("executionErrors", executionErrors);
        out.put("rules", rules);
        out.put("alerts", alerts);
        out.put("fieldClues", fieldClues);
        out.put("causes", causes);
        out.put("suggestions", suggestions);
        out.put("note", "根因分析基于 quality_result.rule_detail、job_exec_log、quality_rule、field_mapping 与 alert_record 的真实记录汇总，仅作排查参考，不替代人工定位");
        return out;
    }

    /**
     * 字段级根因线索：结合质量规则（字段级）与字段映射的 validateRule/transformRule/isRequired/源字段缺失，
     * 定位可能的异常字段；无 demandId 时从失败批次反推需求（最多 5 个）。
     */
    private List<Map<String, Object>> buildQualityFieldClues(String demandId, List<Map<String, Object>> batches) {
        List<String> demandIds = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            demandIds.add(demandId);
        } else if (batches != null) {
            for (Map<String, Object> b : batches) {
                String d = strOf(b.get("demandId"));
                if (StringUtils.hasText(d) && !demandIds.contains(d)) {
                    demandIds.add(d);
                }
                if (demandIds.size() >= 5) {
                    break;
                }
            }
        }
        List<Map<String, Object>> clues = new ArrayList<>();
        for (String dId : demandIds) {
            if (clues.size() >= 20) {
                break;
            }
            DemandApi.Snapshot snap;
            try {
                snap = demandApi.load(dId);
            } catch (Exception e) {
                snap = null;
            }
            if (snap == null) {
                continue;
            }
            List<DemandApi.Mapping> mappings;
            try {
                mappings = demandApi.mappings(snap.demandId(), snap.version());
            } catch (Exception e) {
                mappings = List.of();
            }
            if (mappings.isEmpty()) {
                continue;
            }
            Map<String, List<Map<String, Object>>> rulesByField = new LinkedHashMap<>();
            try {
                List<Map<String, Object>> fieldRules = bizJdbc.queryForList(
                        "SELECT rule_id AS ruleId, field_name AS fieldName, rule_type AS ruleType, action, weight, status "
                                + "FROM quality_rule WHERE (demand_id IS NULL OR demand_id = ?) "
                                + "AND field_name IS NOT NULL AND field_name <> '' ORDER BY create_time DESC LIMIT 100", dId);
                for (Map<String, Object> r : fieldRules) {
                    String fn = strOf(r.get("fieldName"));
                    if (StringUtils.hasText(fn)) {
                        rulesByField.computeIfAbsent(fn.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(r);
                    }
                }
            } catch (Exception ignored) {
                // 字段级规则查询失败不阻断根因分析
            }
            for (DemandApi.Mapping m : mappings) {
                if (clues.size() >= 20) {
                    break;
                }
                String field = m.resultField();
                if (!StringUtils.hasText(field)) {
                    continue;
                }
                List<Map<String, Object>> matched = rulesByField.getOrDefault(field.toLowerCase(Locale.ROOT), List.of());
                boolean hasValidate = StringUtils.hasText(m.validateRule());
                boolean hasTransform = StringUtils.hasText(m.transformRule());
                boolean missingSource = !StringUtils.hasText(m.sourceField()) && !StringUtils.hasText(m.defaultValue());
                boolean required = m.required();
                if (!hasValidate && !hasTransform && matched.isEmpty() && !(required && missingSource)) {
                    continue;
                }
                List<String> hints = new ArrayList<>();
                if (hasValidate) {
                    hints.add("字段配置了校验规则（validateRule：" + truncateText(m.validateRule(), 80) + "），优先核对该规则是否被异常数据触发");
                }
                if (hasTransform) {
                    hints.add("字段配置了转换规则（transformRule：" + truncateText(m.transformRule(), 80) + "），转换失败或空值可能导致行级校验不通过");
                }
                if (missingSource) {
                    hints.add("字段尚未配置源字段或默认值（技术映射缺失），可能产生空值导致校验不通过");
                }
                if (required) {
                    hints.add("字段为必填（isRequired=true），空值会直接影响行级通过率");
                }
                List<Map<String, Object>> ruleBriefs = new ArrayList<>();
                for (Map<String, Object> r : matched) {
                    Map<String, Object> rb = new LinkedHashMap<>();
                    rb.put("ruleId", r.get("ruleId"));
                    rb.put("ruleType", r.get("ruleType"));
                    rb.put("action", r.get("action"));
                    rb.put("weight", r.get("weight"));
                    rb.put("status", r.get("status"));
                    ruleBriefs.add(rb);
                    hints.add("关联字段级质量规则：" + blankDash(strOf(r.get("ruleType"))) + "（动作："
                            + blankDash(strOf(r.get("action"))) + "，权重：" + r.get("weight") + "，状态："
                            + blankDash(strOf(r.get("status"))) + "）");
                }
                Map<String, Object> clue = new LinkedHashMap<>();
                clue.put("demandId", dId);
                clue.put("field", field);
                clue.put("tableKey", m.tableKey());
                clue.put("dataType", m.dataType());
                clue.put("required", required);
                clue.put("validateRule", m.validateRule());
                clue.put("transformRule", m.transformRule());
                clue.put("missingSource", missingSource);
                clue.put("ruleCount", ruleBriefs.size());
                clue.put("rules", ruleBriefs);
                clue.put("hints", hints);
                clues.add(clue);
            }
        }
        return clues;
    }

    /** 质量规则与阈值建议：基于近 N 个批次统计与当前质量规则生成建议（只读，不改规则）。 */
    private Map<String, Object> qualityRuleAdvice(Map<String, Object> args) {
        String demandId = requireArg(args, "demandId");
        String jobId = argStr(args, "jobId");
        int window = clamp(argInt(args, "window", 10), 2, 50);
        CollectDemand demand = demandAppService.require(demandId);
        Set<String> fieldNames = new LinkedHashSet<>();
        for (Map<String, Object> f : parseObjectListLike(demand.getFieldList())) {
            String rf = strOf(f.get("resultField"));
            if (StringUtils.hasText(rf)) {
                fieldNames.add(rf);
            }
        }
        StringBuilder sql = new StringBuilder("SELECT job_id AS jobId, batch_no AS batchNo, total_count AS totalCount, "
                + "pass_count AS passCount, fail_count AS failCount, score, batch_passed AS batchPassed, "
                + "isolate_status AS isolateStatus, rule_detail AS ruleDetail, check_time AS checkTime "
                + "FROM quality_result WHERE demand_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(demandId);
        if (StringUtils.hasText(jobId)) {
            sql.append(" AND job_id = ?");
            params.add(jobId);
        }
        sql.append(" ORDER BY check_time DESC LIMIT ?");
        params.add(window);
        List<Map<String, Object>> rows;
        try {
            rows = resultJdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception e) {
            rows = new ArrayList<>();
        }
        List<Map<String, Object>> batches = new ArrayList<>();
        List<Double> scores = new ArrayList<>();
        int passedBatches = 0;
        int failedBatches = 0;
        Double thresholdVal = null;
        for (Map<String, Object> row : rows) {
            boolean passed = isTrueFlag(row.get("batchPassed"));
            if (passed) {
                passedBatches++;
            } else {
                failedBatches++;
            }
            if (row.get("score") instanceof Number n) {
                scores.add(n.doubleValue());
            }
            if (thresholdVal == null) {
                Map<String, Object> detail = parseJson(strOf(row.get("ruleDetail")));
                if (detail.get("threshold") instanceof Number tn) {
                    thresholdVal = tn.doubleValue();
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("batchNo", row.get("batchNo"));
            item.put("jobId", row.get("jobId"));
            item.put("score", row.get("score"));
            item.put("batchPassed", passed);
            item.put("isolateStatus", row.get("isolateStatus"));
            item.put("totalCount", numOf(row.get("totalCount")));
            item.put("failCount", numOf(row.get("failCount")));
            item.put("checkTime", row.get("checkTime"));
            batches.add(item);
        }
        double sum = 0;
        double min = 0;
        double max = 0;
        boolean firstScore = true;
        for (double s : scores) {
            sum += s;
            if (firstScore) {
                min = s;
                max = s;
                firstScore = false;
            } else {
                min = Math.min(min, s);
                max = Math.max(max, s);
            }
        }
        double avg = scores.isEmpty() ? 0 : round2(sum / scores.size());
        double minScore = scores.isEmpty() ? 0 : round2(min);
        double maxScore = scores.isEmpty() ? 0 : round2(max);
        double failedRate = rows.isEmpty() ? 0 : round2(failedBatches * 100.0 / rows.size());
        BigDecimal threshold = thresholdVal == null ? BigDecimal.valueOf(90) : BigDecimal.valueOf(thresholdVal);
        Integer recommendedThreshold = null;
        List<String> suggestions = new ArrayList<>();
        if (rows.isEmpty()) {
            suggestions.add("该需求暂无质量批次记录，无法给出阈值建议；请先执行采集任务并在质量治理页确认批次质量");
        } else {
            double thr = threshold.doubleValue();
            if (failedBatches > 0 && failedRate >= 30) {
                int recommended = (int) Math.max(60, Math.floor(avg - 5));
                if (recommended < thr) {
                    recommendedThreshold = recommended;
                    suggestions.add("近 " + rows.size() + " 个批次失败率 " + failedRate + "%（" + failedBatches + " 个未通过），平均分 "
                            + avg + " 明显低于当前阈值 " + threshold + "；如业务可接受该质量水平，可评估将阈值下调至约 " + recommended
                            + "（需治理者在质量治理/系统配置中人工调整）");
                } else {
                    suggestions.add("近 " + rows.size() + " 个批次失败率 " + failedRate + "%（" + failedBatches + " 个未通过），平均分 "
                            + avg + " 接近或低于阈值 " + threshold + "；建议优先用 quality_root_cause 排查异常行根因，不建议仅靠下调阈值");
                }
            } else if (failedBatches == 0 && !scores.isEmpty() && min > thr + 3) {
                int recommendedUp = (int) Math.min(100, Math.ceil(thr + 5));
                recommendedThreshold = recommendedUp;
                suggestions.add("近 " + rows.size() + " 个批次全部通过，最低分 " + minScore + " 高于当前阈值 " + threshold
                        + "；可人工评估是否将阈值上调至约 " + recommendedUp + " 以增强质量约束");
            } else if (failedBatches > 0) {
                suggestions.add("近 " + rows.size() + " 个批次中有 " + failedBatches + " 个未通过（失败率 " + failedRate
                        + "%），当前阈值 " + threshold + " 基本匹配当前质量水平，建议保持阈值并针对失败批次排查根因");
            } else {
                suggestions.add("近 " + rows.size() + " 个批次全部通过，平均分 " + avg + "，当前阈值 " + threshold + " 保持稳定即可");
            }
        }
        List<Map<String, Object>> ruleRows = new ArrayList<>();
        try {
            ruleRows = bizJdbc.queryForList("SELECT rule_id AS ruleId, demand_id AS demandId, field_name AS fieldName, "
                    + "rule_type AS ruleType, rule_expr AS ruleExpr, action, weight, status "
                    + "FROM quality_rule WHERE demand_id IS NULL OR demand_id = ? ORDER BY create_time DESC LIMIT 30", demandId);
        } catch (Exception ignored) {
            // 规则查询失败不影响批次统计
        }
        List<Map<String, Object>> ruleInsights = new ArrayList<>();
        double enabledWeightSum = 0;
        int disabledCount = 0;
        int enabledCount = 0;
        for (Map<String, Object> r : ruleRows) {
            if ("停用".equals(strOf(r.get("status")))) {
                disabledCount++;
            } else {
                enabledCount++;
                if (r.get("weight") instanceof Number w) {
                    enabledWeightSum += w.doubleValue();
                }
            }
        }
        if (enabledWeightSum > 1.0001) {
            suggestions.add("启用规则权重合计 " + round2(enabledWeightSum) + " 超过 1.0，建议核对规则权重分配是否合理");
        }
        if (ruleRows.isEmpty()) {
            suggestions.add("该需求尚无可用质量规则（含全局规则），建议在质量治理页补充字段级完整性/有效性等规则后再细化阈值");
        } else if (enabledCount == 0) {
            suggestions.add("当前质量规则全部为停用状态，建议至少启用关键字段规则以持续监控质量");
        }
        for (Map<String, Object> r : ruleRows) {
            String status = strOf(r.get("status"));
            String action = strOf(r.get("action"));
            String fieldName = strOf(r.get("fieldName"));
            List<String> notes = new ArrayList<>();
            if ("停用".equals(status)) {
                notes.add("规则已停用，如需持续治理建议启用");
            }
            if (StringUtils.hasText(fieldName) && !fieldNames.isEmpty() && !fieldNames.contains(fieldName)) {
                notes.add("规则关联字段不在需求当前字段清单中，建议核对或清理");
            }
            if (!"停用".equals(status) && ("告警".equals(action) || !StringUtils.hasText(action))
                    && r.get("weight") instanceof Number w && w.doubleValue() >= 0.2) {
                notes.add("高权重规则当前处置动作为「告警」，如需强约束可评估改为「隔离/阻断」");
            }
            if (!notes.isEmpty()) {
                Map<String, Object> insight = new LinkedHashMap<>();
                insight.put("ruleId", r.get("ruleId"));
                insight.put("fieldName", fieldName);
                insight.put("ruleType", r.get("ruleType"));
                insight.put("action", action);
                insight.put("weight", r.get("weight"));
                insight.put("status", status);
                insight.put("notes", notes);
                ruleInsights.add(insight);
            }
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("batches", rows.size());
        stats.put("avgScore", avg);
        stats.put("minScore", minScore);
        stats.put("maxScore", maxScore);
        stats.put("passedBatches", passedBatches);
        stats.put("failedBatches", failedBatches);
        stats.put("failedRate", failedRate + "%");
        stats.put("threshold", threshold);
        stats.put("enabledRules", enabledCount);
        stats.put("disabledRules", disabledCount);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", demandId);
        out.put("demandName", demand.getDemandName());
        out.put("jobId", jobId);
        out.put("window", window);
        out.put("statistics", stats);
        out.put("recommendedThreshold", recommendedThreshold);
        out.put("batches", batches);
        out.put("rules", ruleRows);
        out.put("ruleInsights", ruleInsights);
        out.put("suggestions", suggestions);
        out.put("note", "建议基于近 " + window + " 个批次的通过率/质量分与现有质量规则自动生成，仅作评估参考；阈值、规则权重与处置动作需由数据治理者在质量治理页人工调整");
        return out;
    }

    /** 高危：数据治理者更新质量规则（规则字段/表达式/动作/权重/状态；全局阈值属部署配置不在本工具范围）。 */
    private Map<String, Object> updateQualityRule(Map<String, Object> args) {
        String ruleId = requireArg(args, "ruleId");
        QualityRule patch = new QualityRule();
        List<String> changedFields = new ArrayList<>();
        if (args.containsKey("fieldName")) {
            String fieldName = argStr(args, "fieldName");
            patch.setFieldName(fieldName == null ? "" : fieldName);
            changedFields.add("fieldName");
        }
        String ruleType = argStr(args, "ruleType");
        if (ruleType != null) {
            patch.setRuleType(ruleType);
            changedFields.add("ruleType");
        }
        if (args.containsKey("ruleExpr")) {
            Object rawExpr = args.get("ruleExpr");
            String expr = null;
            if (rawExpr instanceof Map<?, ?> || rawExpr instanceof List<?>) {
                expr = toJson(rawExpr);
            } else if (rawExpr != null) {
                expr = String.valueOf(rawExpr).trim();
            }
            patch.setRuleExpr(expr == null ? "" : expr);
            changedFields.add("ruleExpr");
        }
        String action = argStr(args, "action");
        if (action != null) {
            patch.setAction(action);
            changedFields.add("action");
        }
        if (args.get("weight") != null) {
            try {
                patch.setWeight(new BigDecimal(String.valueOf(args.get("weight")).trim()));
            } catch (Exception e) {
                throw BizException.badRequest("weight 需为 0~1 之间的数字");
            }
            changedFields.add("weight");
        }
        String status = argStr(args, "status");
        if (status != null) {
            patch.setStatus(status);
            changedFields.add("status");
        }
        if (changedFields.isEmpty()) {
            throw BizException.badRequest("至少需要提供一个要修改的字段：fieldName/ruleType/ruleExpr/action/weight/status");
        }
        QualityRule updated = qualityService.updateRule(ruleId, patch);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ruleId", updated.getRuleId());
        out.put("demandId", updated.getDemandId());
        out.put("fieldName", updated.getFieldName());
        out.put("ruleType", updated.getRuleType());
        out.put("ruleExpr", updated.getRuleExpr());
        out.put("action", updated.getAction());
        out.put("weight", updated.getWeight());
        out.put("status", updated.getStatus());
        out.put("changedFields", changedFields);
        out.put("note", "质量规则已更新（已写入质量规则审计）；全局质量阈值（sdp.worker.quality-threshold）属于部署配置，AI 无法在线修改；规则变更后可在质量治理页对历史批次执行复算验证");
        return out;
    }

    /** 治理合规检查：聚合出境评估、对外共享、授权依据缺失、停用规则、未关闭高等级告警与近期高危 AI 操作。 */
    private Map<String, Object> governanceComplianceCheck(Map<String, Object> args) {
        int days = clamp(argInt(args, "days", 30), 1, 180);
        int limit = clamp(argInt(args, "limit", 10), 1, 50);
        Timestamp since = Timestamp.valueOf(LocalDateTime.now().minusDays(days));
        List<Map<String, Object>> riskItems = new ArrayList<>();
        Map<String, Object> summary = new LinkedHashMap<>();

        List<Map<String, Object>> crossBorderList;
        try {
            crossBorderList = bizJdbc.queryForList(
                    "SELECT demand_id AS demandId, demand_name AS demandName, status, cross_border_status AS crossBorderStatus, "
                            + "owner_id AS ownerId, update_time AS updateTime FROM collect_demand WHERE is_deleted = 0 "
                            + "AND cross_border = 1 AND (cross_border_status IS NULL OR cross_border_status <> '已通过') "
                            + "ORDER BY update_time DESC LIMIT ?", limit);
        } catch (Exception e) {
            crossBorderList = new ArrayList<>();
        }
        summary.put("crossBorderPending", crossBorderList.size());
        for (Map<String, Object> d : crossBorderList) {
            String status = strOf(d.get("crossBorderStatus"));
            riskItems.add(riskItem("CROSS_BORDER_ASSESSMENT", "高", strOf(d.get("demandId")), strOf(d.get("demandName")),
                    "涉及数据出境但出境安全评估状态为「" + (StringUtils.hasText(status) ? status : "未评估") + "」",
                    "需求详情 / 合规管理"));
        }

        List<Map<String, Object>> externalShareList;
        try {
            externalShareList = bizJdbc.queryForList(
                    "SELECT demand_id AS demandId, demand_name AS demandName, status, share_scope AS shareScope, "
                            + "usage_limit AS usageLimit, auth_basis AS authBasis, owner_id AS ownerId, update_time AS updateTime "
                            + "FROM collect_demand WHERE is_deleted = 0 AND share_scope = '对外共享' "
                            + "AND status NOT IN ('已归档', '已驳回') ORDER BY update_time DESC LIMIT ?", limit);
        } catch (Exception e) {
            externalShareList = new ArrayList<>();
        }
        summary.put("externalShareActive", externalShareList.size());
        for (Map<String, Object> d : externalShareList) {
            riskItems.add(riskItem("EXTERNAL_SHARE", "中", strOf(d.get("demandId")), strOf(d.get("demandName")),
                    "共享范围上限为「对外共享」（状态：" + blankDash(strOf(d.get("status"))) + "），请确认对外共享审批与脱敏要求",
                    "需求详情 / 脱敏规则"));
        }

        List<Map<String, Object>> emptyAuthList;
        try {
            emptyAuthList = bizJdbc.queryForList(
                    "SELECT demand_id AS demandId, demand_name AS demandName, status, update_time AS updateTime "
                            + "FROM collect_demand WHERE is_deleted = 0 AND (auth_basis IS NULL OR TRIM(auth_basis) = '') "
                            + "ORDER BY update_time DESC LIMIT ?", limit);
        } catch (Exception e) {
            emptyAuthList = new ArrayList<>();
        }
        summary.put("emptyAuthBasis", emptyAuthList.size());
        for (Map<String, Object> d : emptyAuthList) {
            riskItems.add(riskItem("EMPTY_AUTH_BASIS", "高", strOf(d.get("demandId")), strOf(d.get("demandName")),
                    "授权依据（authBasis）为空，不满足合规硬门禁", "需求详情"));
        }

        int disabledRules = 0;
        try {
            Integer n = bizJdbc.queryForObject("SELECT COUNT(*) FROM quality_rule WHERE status = '停用'", Integer.class);
            disabledRules = n == null ? 0 : n;
        } catch (Exception ignored) {
            // 规则统计失败不阻断合规检查
        }
        summary.put("disabledQualityRules", disabledRules);
        if (disabledRules > 0) {
            riskItems.add(riskItem("QUALITY_RULE_DISABLED", "中", "quality_rule", "质量规则",
                    "存在 " + disabledRules + " 条已停用的质量规则，异常可能无法及时发现", "质量治理页"));
        }

        List<Map<String, Object>> openAlerts;
        try {
            openAlerts = bizJdbc.queryForList(
                    "SELECT record_id AS recordId, rule_id AS ruleId, demand_id AS demandId, job_id AS jobId, level, "
                            + "content, handle_status AS handleStatus, alert_time AS alertTime FROM alert_record "
                            + "WHERE level IN ('P0','P1') AND handle_status <> '已关闭' ORDER BY alert_time DESC LIMIT ?", limit);
        } catch (Exception e) {
            openAlerts = new ArrayList<>();
        }
        summary.put("openHighLevelAlerts", openAlerts.size());
        for (Map<String, Object> a : openAlerts) {
            Map<String, Object> item = riskItem("OPEN_HIGH_ALERT", "P0".equals(strOf(a.get("level"))) ? "高" : "中",
                    strOf(a.get("recordId")), strOf(a.get("level")),
                    truncateText(strOf(a.get("content")), 120) + "（状态：" + blankDash(strOf(a.get("handleStatus"))) + "）",
                    "监控告警页");
            item.put("demandId", a.get("demandId"));
            item.put("jobId", a.get("jobId"));
            riskItems.add(item);
        }

        List<Map<String, Object>> highRiskByAction = new ArrayList<>();
        try {
            highRiskByAction = bizJdbc.queryForList(
                    "SELECT action, COUNT(*) AS cnt FROM audit_log WHERE module = 'agent' AND action LIKE 'tool.%' "
                            + "AND detail LIKE '%confirmed=true%' AND op_time >= ? GROUP BY action ORDER BY cnt DESC", since);
        } catch (Exception ignored) {
            // 审计统计失败不阻断合规检查
        }
        int highRiskCalls = 0;
        for (Map<String, Object> r : highRiskByAction) {
            highRiskCalls += numOf(r.get("cnt"));
        }
        summary.put("highRiskAgentToolCalls", highRiskCalls);
        if (highRiskCalls > 0) {
            riskItems.add(riskItem("HIGH_RISK_AGENT_ACTION", "中", "agent", "AI 高危操作",
                    "近 " + days + " 天经人工确认执行的 AI 高危写操作 " + highRiskCalls + " 次（动作："
                            + highRiskByAction.size() + " 类），建议抽查审计详情", "审计日志页"));
        }
        List<Map<String, Object>> recentHighRiskCalls = new ArrayList<>();
        try {
            List<Map<String, Object>> rows = bizJdbc.queryForList(
                    "SELECT op_time AS opTime, username, action, biz_id AS bizId, detail FROM audit_log "
                            + "WHERE module = 'agent' AND action LIKE 'tool.%' AND detail LIKE '%confirmed=true%' "
                            + "AND op_time >= ? ORDER BY op_time DESC LIMIT ?", since, limit);
            for (Map<String, Object> row : rows) {
                Map<String, Object> m = new LinkedHashMap<>(row);
                m.put("detail", truncateText(strOf(row.get("detail")), 160));
                recentHighRiskCalls.add(m);
            }
        } catch (Exception ignored) {
            // 审计明细查询失败不阻断合规检查
        }

        List<String> suggestions = new ArrayList<>();
        if (!crossBorderList.isEmpty()) {
            suggestions.add("对涉出境需求在需求详情/合规管理页完成出境安全评估并更新 crossBorderStatus，未通过前不得对外提供或出境");
        }
        if (!externalShareList.isEmpty()) {
            suggestions.add("复核共享范围为「对外共享」的需求审批依据、允许用途与脱敏规则配置");
        }
        if (!emptyAuthList.isEmpty()) {
            suggestions.add("补齐授权依据（authBasis），授权依据是需求合规硬门禁");
        }
        if (disabledRules > 0) {
            suggestions.add("在质量治理页复核已停用的质量规则，确认是否有意停用并启用关键规则");
        }
        if (!openAlerts.isEmpty()) {
            suggestions.add("在监控告警页（/monitor/alerts）认领并处理未关闭的 P0/P1 告警");
        }
        if (highRiskCalls > 0) {
            suggestions.add("在审计日志页（/compliance/audit）抽查 AI 高危写操作的确认记录与业务结果是否一致");
        }
        if (riskItems.isEmpty()) {
            suggestions.add("近 " + days + " 天未发现上述合规风险项，保持现有治理巡检频率即可");
        }
        suggestions.add("本工具只读，不会修改需求、规则或告警状态；处理请前往对应页面由具备权限的人员操作");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("summary", summary);
        out.put("crossBorderDemands", crossBorderList);
        out.put("externalShareDemands", externalShareList);
        out.put("emptyAuthDemands", emptyAuthList);
        out.put("openAlerts", openAlerts);
        out.put("highRiskAgentTools", highRiskByAction);
        out.put("recentHighRiskCalls", recentHighRiskCalls);
        out.put("riskItems", riskItems);
        out.put("suggestions", suggestions);
        out.put("note", "合规检查基于 collect_demand、quality_rule、alert_record、audit_log 的真实记录汇总，仅作治理巡检提示，不构成合规结论");
        return out;
    }

    /**
     * 血缘影响解读（只读）：给定 assetId 或 demandId（可带 field/direction），
     * 复用 GovernanceService 血缘/影响分析，输出上下游节点、边、受影响需求与任务、风险提示与影响建议。
     */
    private Map<String, Object> getLineageImpact(Map<String, Object> args) {
        String assetId = argStr(args, "assetId");
        String demandId = argStr(args, "demandId");
        String field = argStr(args, "field");
        String direction = argStr(args, "direction");
        if (!StringUtils.hasText(assetId) && !StringUtils.hasText(demandId)) {
            throw BizException.badRequest("assetId 与 demandId 至少填写一个");
        }
        String dir = StringUtils.hasText(direction) ? direction.toLowerCase(Locale.ROOT) : "both";
        if (!List.of("upstream", "downstream", "both").contains(dir)) {
            throw BizException.badRequest("direction 仅支持 upstream/downstream/both");
        }
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        List<Map<String, Object>> demands = new ArrayList<>();
        List<Map<String, Object>> jobs = new ArrayList<>();
        Set<String> nodeKeys = new LinkedHashSet<>();
        Set<String> edgeIds = new LinkedHashSet<>();
        Set<String> demandIds = new LinkedHashSet<>();
        Set<String> jobIds = new LinkedHashSet<>();
        if (StringUtils.hasText(assetId)) {
            appendImpact(governanceService.impact(assetId, field, dir),
                    nodes, nodeKeys, edges, edgeIds, demands, demandIds, jobs, jobIds);
        } else {
            Map<String, Object> lineage = governanceService.lineage(demandId, null, field);
            appendLineageEdges(lineage, edges, edgeIds);
            DemandApi.Snapshot snap = demandApi.load(demandId);
            if (snap != null) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("demandId", snap.demandId());
                d.put("demandName", snap.demandName());
                d.put("status", snap.status());
                if (demandIds.add(snap.demandId())) {
                    demands.add(d);
                }
            }
            List<String> seeds = new ArrayList<>();
            for (Map<String, Object> e : edges) {
                for (String key : List.of("dstAsset", "srcAsset")) {
                    String a = strOf(e.get(key));
                    if (StringUtils.hasText(a) && !seeds.contains(a)) {
                        seeds.add(a);
                    }
                }
            }
            for (int i = 0; i < Math.min(3, seeds.size()); i++) {
                try {
                    appendImpact(governanceService.impact(seeds.get(i), field, dir),
                            nodes, nodeKeys, edges, edgeIds, demands, demandIds, jobs, jobIds);
                } catch (Exception e) {
                    log.warn("lineage impact seed failed assetId={}: {}", seeds.get(i), e.getMessage());
                }
            }
        }
        List<Map<String, Object>> activeDemands = new ArrayList<>();
        List<Map<String, Object>> activeJobs = new ArrayList<>();
        for (Map<String, Object> d : demands) {
            String st = strOf(d.get("status"));
            if (!"已归档".equals(st) && !"已驳回".equals(st)) {
                activeDemands.add(d);
            }
        }
        for (Map<String, Object> j : jobs) {
            if ("启用".equals(strOf(j.get("jobStatus")))) {
                activeJobs.add(j);
            }
        }
        List<String> risks = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        if (nodes.isEmpty() && edges.isEmpty()) {
            risks.add("未查询到该对象的血缘记录，可能尚未同步血缘或未被采集链路引用");
            suggestions.add("可在治理血缘页对相关需求执行血缘同步后再分析影响范围");
        } else {
            if (!activeDemands.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (int i = 0; i < Math.min(5, activeDemands.size()); i++) {
                    Map<String, Object> d = activeDemands.get(i);
                    names.add(blankDash(strOf(d.get("demandName"))) + "（" + blankDash(strOf(d.get("status"))) + "）");
                }
                risks.add("变更将影响 " + activeDemands.size() + " 个在途/已完成需求：" + String.join("、", names));
            }
            if (!activeJobs.isEmpty()) {
                risks.add("涉及 " + activeJobs.size() + " 个启用中的采集任务，可能影响定时产出，建议评估调度窗口");
            }
            if ("both".equals(dir) || "upstream".equals(dir)) {
                int related = 0;
                for (Map<String, Object> n : nodes) {
                    if (n.get("depth") instanceof Number dn && dn.intValue() > 0) {
                        related++;
                    }
                }
                if (related > 0) {
                    risks.add("沿血缘可追溯到 " + related + " 个上下游关联节点（最大深度 6），中间任一环节变更都可能传导");
                }
            }
        }
        suggestions.add("变更前先在血缘治理页核对上下游资产与字段，必要时通知受影响需求负责人");
        if (!activeJobs.isEmpty()) {
            suggestions.add("涉及启用任务时建议在低峰期变更，变更后手动触发一次采集并核对新批次质量（quality_overview）");
        }
        suggestions.add("本工具只读，不会修改血缘关系、资产或任务；血缘同步请在血缘治理页操作");
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("nodeCount", nodes.size());
        summary.put("edgeCount", edges.size());
        summary.put("demandCount", demands.size());
        summary.put("jobCount", jobs.size());
        summary.put("activeDemandCount", activeDemands.size());
        summary.put("activeJobCount", activeJobs.size());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("assetId", assetId);
        out.put("demandId", demandId);
        out.put("field", field);
        out.put("direction", dir);
        out.put("summary", summary);
        out.put("nodes", nodes.size() > 60 ? new ArrayList<>(nodes.subList(0, 60)) : nodes);
        out.put("edges", edges.size() > 60 ? new ArrayList<>(edges.subList(0, 60)) : edges);
        out.put("impactedDemands", demands);
        out.put("impactedJobs", jobs);
        out.put("risks", risks);
        out.put("suggestions", suggestions);
        out.put("note", "影响分析基于 data_lineage 血缘边做上下游 BFS（最大深度 6），仅反映已登记血缘的影响面，不含未入库的临时使用方");
        return out;
    }

    private void appendImpact(Map<String, Object> impact, List<Map<String, Object>> nodes, Set<String> nodeKeys,
                              List<Map<String, Object>> edges, Set<String> edgeIds,
                              List<Map<String, Object>> demands, Set<String> demandIds,
                              List<Map<String, Object>> jobs, Set<String> jobIds) {
        if (impact == null) {
            return;
        }
        if (impact.get("nodes") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) {
                    continue;
                }
                Map<String, Object> node = castMap(m);
                String key = strOf(node.get("assetId")) + "|" + (node.get("field") == null ? "" : strOf(node.get("field")));
                if (nodeKeys.add(key) && nodes.size() < 80) {
                    nodes.add(node);
                }
            }
        }
        if (impact.get("edges") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) {
                    continue;
                }
                Map<String, Object> edge = castMap(m);
                String key = strOf(edge.get("lineageId"));
                if (!StringUtils.hasText(key)) {
                    key = strOf(edge.get("srcAsset")) + "->" + strOf(edge.get("dstAsset"));
                }
                if (edgeIds.add(key) && edges.size() < 80) {
                    edges.add(edge);
                }
            }
        }
        appendNamedItems(impact.get("demands"), "demandId", demands, demandIds);
        appendNamedItems(impact.get("jobs"), "jobId", jobs, jobIds);
    }

    private void appendLineageEdges(Map<String, Object> lineage, List<Map<String, Object>> edges, Set<String> edgeIds) {
        if (lineage == null || !(lineage.get("edges") instanceof List<?> list)) {
            return;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                continue;
            }
            Map<String, Object> edge = castMap(m);
            String key = strOf(edge.get("lineageId"));
            if (!StringUtils.hasText(key)) {
                key = strOf(edge.get("srcAsset")) + "->" + strOf(edge.get("dstAsset"));
            }
            if (edgeIds.add(key) && edges.size() < 80) {
                edges.add(edge);
            }
        }
    }

    private void appendNamedItems(Object raw, String idKey, List<Map<String, Object>> target, Set<String> seen) {
        if (!(raw instanceof List<?> list)) {
            return;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                continue;
            }
            Map<String, Object> item = castMap(m);
            String id = strOf(item.get(idKey));
            if (StringUtils.hasText(id) && seen.add(id) && target.size() < 60) {
                target.add(item);
            }
        }
    }

    private Map<String, Object> riskItem(String type, String level, String objectId, String objectName,
                                         String description, String path) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", type);
        item.put("level", level);
        item.put("objectId", objectId);
        item.put("objectName", objectName);
        item.put("description", description);
        item.put("path", path);
        return item;
    }

    private void addUnique(List<String> list, String text) {
        if (StringUtils.hasText(text) && !list.contains(text) && list.size() < 12) {
            list.add(text);
        }
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private String truncateText(String text, int maxLen) {
        if (text == null) {
            return null;
        }
        return text.length() > maxLen ? text.substring(0, maxLen) + "…" : text;
    }

    private Map<String, Object> truncateRow(Map<String, Object> row, String key, int maxLen) {
        if (row == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>(row);
        Object v = m.get(key);
        if (v != null) {
            String s = String.valueOf(v);
            if (s.length() > maxLen) {
                m.put(key, s.substring(0, maxLen) + "…");
            }
        }
        return m;
    }

    private int numOf(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }

    /** 平台知识库（静态内置，供对话式 AI 回答平台使用问题）。 */
    private static final List<String[]> PLATFORM_KNOWLEDGE = List.of(
            new String[]{"采集主流程", "主流程,流程,步骤,业务线和角色",
                    "标准流程：1) 需求提交者在需求登记创建采集需求（字段清单+授权依据）并提交审核，也可在 AI 工作台由需求提交助手经确认卡片确认后创建（初始「待审核」，字段上限 150，对话中不支持上传附件）；2) 审核者在审批中心通过需求后状态变为「开发中」；"
                            + "3) 采集执行者关联已有数据源（可绑定多个数据源，每个绑定有 sourceKey、sourceConfig 覆盖与 variables 取值；绑定后需求状态「采集中」）；4) 补全技术映射（每个字段需 sourceField 或 defaultValue，需提交全量字段）；"
                            + "5) 创建采集任务（每个数据源绑定单独建一条任务，创建后需求进入「已完成」）；6) 手动触发任务执行，查看结果表、质量与告警。"},
            new String[]{"角色与权限", "角色,权限,提交者,执行者,治理者,审核者,管理员,RBAC",
                    "角色：需求提交者（注册/编辑/查重需求，查看审批与结果）、采集执行者（管理数据源/关联需求/补全技术映射/建任务/触发执行/查看结果、质量、告警）、"
                            + "数据治理者（质量规则与批次治理、血缘、脱敏、审计）、审核者（需求与脚本/映射草案审批、审计与质量只读）、管理者（全部权限）。AI 工具按当前登录用户的真实权限校验，越权会被拒绝。"},
            new String[]{"数据源类型与配置", "数据源,DB,API,FILE,SERVICE,连接配置,connConfig",
                    "支持 DB/API/FILE/SERVICE。DB 连接配置常用 url、username、password、sql；API 常用 url 或 baseUrl+listPath；"
                            + "FILE 常用 path（本地目录，支持 rootPath 限定根目录）、delimiter、encoding、hasHeader；SERVICE 需 baseUrl、endpoint、resultTable 或 resultTables、incrementalColumn。"
                            + "连接配置或绑定参数中可使用模板变量：${var:默认值} 引用绑定 variables，${watermark}、${lastSuccessTime}、${batchNo}、${maxRows}、${page}、${round} 等系统变量；DB 的 SQL 参数以 __sdp_sql_params 绑定防注入。"
                            + "密码类凭据加密存储，AI 只看到脱敏值，创建数据源后建议先做 test_source 连通性测试。"},
            new String[]{"技术映射补全", "技术映射,映射,sourceField,defaultValue,resultField,tableKey",
                    "技术映射在需求审核通过后由执行者补全：每个字段必须填 sourceField 或 defaultValue；结果表已有数据时不允许调整 tableKey；"
                            + "修改源字段或 tableKey 会同步重建结果表并重置关联任务水位。update_technical_mappings 支持只提交要修改的字段，工具层会与现有映射合并后全量提交。"},
            new String[]{"采集任务与调度", "任务,Cron,调度,触发,dependsOn,DAG",
                    "采集任务使用 Quartz Cron（6/7 位，如 0 0/10 * * * ?）；创建前置：需求已关联数据源绑定（多源时需指定 demandSourceId）、技术映射完整、依赖任务存在且无环；新建任务默认「停用」（不参与定时调度）；"
                            + "手动触发不受启停限制，需 job:run 权限；同数据源并发调度可能产生冲突（需求关联多个数据源时按绑定区分，不同绑定互不冲突），可在调度时间轴查看；"
                            + "执行时按数据源配置的 rateLimit/minInterval 进程内同源串行限流。"},
            new String[]{"采集结果与质量", "结果,结果表,质量,质量分,批次,quality_result,result_table_meta",
                    "采集结果物理表按需求分表（默认表 r_<demandId 小写>，数据服务多结果表按 tableKey 分子表）；多数据源绑定按来源分表，非默认绑定（sourceKey≠default）的有效 tableKey 为 sourceKey__tableKey 或纯 sourceKey，单源默认绑定保持原表名兼容；result_table_meta 记录累计行数、最近批次和最近采集时间；"
                            + "job_exec_log 记录每次执行的 demandSourceId/sourceKey/source_id 来源标识；quality_result 按批次记录 total_count/pass_count/fail_count/score/batch_passed，可用 quality_overview 查看通过率与失败批次。"},
            new String[]{"参数变量与多源绑定", "参数变量,variables,sourceKey,绑定,多源,模板,demandSourceId,source-bindings,分表",
                    "需求可绑定多个数据源（demand_source：demand_id、source_id、source_key、source_config、variables、sort_no、status），单源或存量绑定 source_key 为 default；"
                            + "sourceKey 规则 [A-Za-z][A-Za-z0-9_]{0,11}，同一需求内唯一；绑定弹窗按数据源类型的 bindingSchema（可覆盖键）与 variableDefs（变量定义：key/type/required/default/options/secret）填写并做带参试运行；"
                            + "接口：GET/POST /api/v1/demands/{id}/source-bindings、PUT/DELETE /api/v1/demands/{id}/source-bindings/{bindingId}；"
                            + "变量可在 sourceConfig/connConfig 中以 ${变量名} 或 ${变量名:默认值} 模板引用，也可在测试（POST /api/v1/sources/{id}/test 带 bindingParams/variables）和 AI 工具 test_source/get_source_schema（传 bindingId 或 demandId+sourceKey 及 bindingParams）中带参试运行；"
                            + "多源时每个绑定单独创建任务（collect_job.demand_source_id/source_key），执行与结果按来源隔离，非默认绑定有效 tableKey 不可超过 40 字符且仅含字母数字下划线。"},
            new String[]{"告警与监控", "告警,监控,alert_record,认领,关闭",
                    "告警记录存于 alert_record，level 为 P0/P1/P2 等级，handle_status 表示处理状态（待处理/处理中/已关闭等）；"
                            + "执行者可查看、认领和关闭本人任务的告警；告警规则由管理者或治理者维护。"},
            new String[]{"审批中心", "审批,审批流,DEMAND,SCRIPT,MAPPING,审核",
                    "审批中心统一处理三类待办：DEMAND（待审核需求）、SCRIPT（待审批脚本）、MAPPING（待审批映射草案）。"
                            + "需求审批通过进入「开发中」；脚本审批通过变为「已生效」（硬门禁：当前内容必须存在与之哈希一致的 PASS/WARN 静态检查结果，未检查、检查过期或 FAIL 时审批通过会被拒绝，需驳回让提交人在脚本工作台重新检查后提交）；"
                            + "脚本待办列表与审批弹窗会展示安全检查状态、是否过期、依赖/网络白名单、默认参数、检查发现项与脚本内容预览；映射草案审批通过变为「已通过」。审批决策写入 approval_record 并记审计。"},
            new String[]{"脚本工作台与沙箱执行", "脚本,脚本工作台,脚本审批,沙箱,Monaco,sandbox,AI_SCRIPT,scriptId,SDP_PARAMS,试运行,静态检查",
                    "脚本工作台位于「业务主线 → 脚本工作台」（/scripts，权限 script:view；新建/编辑/试运行/提交审批需 script:manage，默认管理员、脚本开发者与采集执行者拥有）。"
                            + "脚本生命周期：草稿 → 静态安全检查（PASS/WARN/FAIL）→ 沙箱试运行（mode=dry_run）→ 提交审批（门禁：当前内容静态检查无 error 并刷新 last_check_*）→ 审批通过生效（门禁：last_check 为 PASS/WARN 且哈希与当前内容一致）→ 停用/版本回滚；已生效脚本修改保存会自动退回草稿并清空检查结果。"
                            + "脚本契约：环境变量 SDP_PARAMS（JSON 参数，自动合并水位线与任务上下文）、SDP_INPUT_FILE（样例输入 JSON 文件路径）、SDP_NETWORK_WHITELIST、SDP_TASK_ID、SDP_DRY_RUN；stdout 末行输出 JSON 数组或 {rows, watermarkHint, warnings}，行内可用 __sdp_result_table 标记多结果表。"
                            + "安全红线：禁止内网地址与非白名单外网（网络白名单留空即禁外网）、禁止运行期安装依赖（依赖清单必须在镜像白名单内）、禁用命令执行/文件写入系统路径/动态代码执行等危险 API（静态扫描提前阻断）；沙箱服务（sandbox-service，端口 3090）不可用时仍可编辑与静态检查，但试运行与 AI_SCRIPT 采集执行会被拒绝。"
                            + "AI_SCRIPT 数据源配置可指定 scriptId 与 params；未指定时按关联需求匹配最近一次审批生效的脚本，执行前还会再次校验已生效 + 审批哈希一致 + 检查新鲜。"},
            new String[]{"审计与合规", "审计,audit_log,合规,脱敏,导出",
                    "audit_log 记录模块/动作/业务对象/操作人/详情，按时间分区并在线保留 6 个月；脱敏规则控制敏感字段展示与导出；"
                            + "结果导出需 result:export 权限。AI 执行的每个工具调用同样写入审计（module=agent, action=tool.<name>）。"},
            new String[]{"AI 助手能力与安全", "AI,助手,工作台,抽屉,工具,确认,高危",
                    "AI 助手提供独立工作台（/ai）和全局右侧抽屉，按角色提供技能。可查询需求/数据源/任务/执行/结果/质量/告警/审批/审计/平台知识；"
                            + "高危写操作共 7 个：create_demand（创建需求）、create_source（创建数据源）、bind_demand_source（关联数据源，支持 sourceKey/sourceConfig/variables 多源绑定）、update_technical_mappings（补全映射）、create_job（创建任务，多源时传 demandSourceId）、run_job（触发任务）、update_quality_rule（更新质量规则），必须经用户在界面二次确认后执行，并记录审计；AI 只按当前用户权限操作，不会泄露凭据明文；"
                            + "get_source_schema 与 test_source 支持按绑定（bindingId 或 demandId+sourceKey）带 bindingParams/variables 试运行，绑定参数与变量定义随 schema 返回。"
                            + "需求提交助手支持 assess_demand_feasibility（需求可行性评估与语义查重：要素完整性/字段规范/合规门禁/相似需求候选/规范草稿，只读）与 create_demand（高危需确认）；"
                            + "审核助手支持 get_approval_detail（待审 DEMAND/SCRIPT/MAPPING 上下文、风险点与 opinionDraft 审核意见草稿，可在审批中心弹窗一键回填）与 get_demand_version_diff（需求历史版本字段/合规属性差异与风险提示）；"
                            + "数据治理助手支持 quality_root_cause（失败批次根因分析与 fieldClues 字段级线索）、quality_rule_advice（基于历史批次与现有规则的阈值/规则建议）、get_lineage_impact（按资产/需求分析上下游血缘影响，只读）、update_quality_rule（高危需确认，修改质量规则表达式/动作/权重/状态）与 governance_compliance_check（出境评估/对外共享/授权依据/停用规则/未关闭高等级告警/高危 AI 操作合规检查）；"
                            + "平台知识检索 search_knowledge 支持按 category 分类与 sourceType 过滤、关键词/标签命中优先与 Redis 热点缓存。审核与治理写入请先看确认卡片与审计记录。"},
            new String[]{"数据源样例字段", "样例,字段,schema,脱敏,get_source_schema,SERVICE,结果表",
                    "get_source_schema 会读取数据源配置并拉取样例字段（可选传 bindingId/demandId+sourceKey 按绑定带 bindingParams/variables 采样，并返回 variableDefs 与 bindingConfig）：DB 执行限时查询少量样例行，FILE/API 拉取少量样例行，SERVICE 只读采样采集服务结果表（不触发采集，按 resultTable/resultTables 解析表名），"
                            + "推断字段名与数据类型，样例值经 MaskingService 强制脱敏（敏感字段按规则打码），用于设计字段映射。SERVICE 状态类接口无结果表时返回 EMPTY，凭据已脱敏。"},
            new String[]{"Webhook 结果订阅", "webhook,订阅,回调地址,签名密钥,HMAC,X-SDP-Signature,result.ready,webhook.test,投递,投递记录,重试,补偿,待人工处理,推送",
                    "Webhook 结果订阅位于「系统 → Webhook 推送」（/system/webhooks，权限 webhook:manage，默认管理员与采集执行者拥有；管理员可管理全部订阅，其他用户只能维护本人创建的订阅并查看其投递记录），页面含订阅管理、投递记录、使用说明三个标签页。"
                            + "用途：采集任务成功落库后平台主动 POST 推送 result.ready 事件（仅此一种可订阅业务事件，webhook.test 仅用于测试），与开放 API 的拉取方式互补；载荷只含采集结果摘要，不含明细，明细需通过开放 API GET /open-api/v1/results 拉取。"
                            + "使用步骤：1) 准备接收端点：回调地址由接收方自行提供并开发接收接口，须为 http:// 或 https:// 开头、长度不超过 512，且能从 sdp-back 容器出网访问，接收 POST JSON 并返回 HTTP 2xx；"
                            + "2) 新建订阅：填写订阅名称、回调地址、订阅事件 result.ready、状态；自定义密钥可留空（系统自动生成 whsec_ 开头的签名密钥）或填入接收端已有密钥；"
                            + "3) 密钥仅在创建或重置时明文展示一次，需立即复制给接收端（加密存储，加密依赖 SDP_CRYPTO_KEY，变更该密钥会导致历史订阅密钥无法解密）；重置密钥后旧密钥立即失效；"
                            + "4) 连通性测试：订阅列表点「测试」会向回调地址发送一条 webhook.test 事件（仅尝试 1 次），返回 ok/status/responseCode/error；"
                            + "5) 投递记录页可按订阅、事件（result.ready/webhook.test）、状态筛选，展开行可看 Payload、响应码、最近错误、下次重试时间，未成功的记录可点「重试」人工补偿。"
                            + "投递协议：HTTP POST，Content-Type application/json;charset=UTF-8，User-Agent SDP-Webhook/1.0；请求头 X-SDP-Event 事件类型、X-SDP-Delivery 投递 ID（重试复用，建议接收端据此做幂等去重）、X-SDP-Timestamp 毫秒时间戳、X-SDP-Signature 签名。"
                            + "签名算法：X-SDP-Signature = hex(HMAC_SHA256(secret, X-SDP-Timestamp + \".\" + 原始请求体字符串))，请求体必须使用原始原文，不能重新格式化或重新序列化。"
                            + "result.ready 载荷字段：event、deliveryId、timestamp、demandId、demandName、jobId、jobName、batchNo、traceId、rowCount、validCount、duplicateCount、invalidCount、qualityScore、qualityPassed、collectTime。"
                            + "成功与重试：接收端返回 HTTP 2xx 记为「成功」并更新订阅最近成功投递时间；非 2xx、网络异常或超时（默认 5 秒）记为「失败」；定时任务默认启动延迟 15 秒、每 10 秒轮询到期记录，按指数退避 30 秒 × 2^(n-1) 重试、封顶 10 分钟，默认最多 5 次（配置项 SDP_WEBHOOK_MAX_ATTEMPTS、SDP_WEBHOOK_POLL_MS、SDP_WEBHOOK_INITIAL_DELAY_MS、SDP_WEBHOOK_TIMEOUT_SECONDS）；"
                            + "达到最大次数转「待人工处理」并触发 P2 告警规则 ar_webhook_fail；投递状态为待投递/成功/失败/待人工处理；订阅停用或删除后其未完成投递转「待人工处理」，且仅启用的订阅会接收新事件；已成功的投递不能重试，人工重试会清零尝试次数并立即重新投递。"
                            + "排查提示：HTTP 401 多为接收端仍用旧密钥验签；连接超时/拒绝检查网络可达性、端口与 TLS 证书；非 2xx 按接收端返回内容排查。注意告警中心的 WEBHOOK 通知渠道（SDP_ALERT_WEBHOOK_URL）与本模块无关。页面「使用说明」标签页提供完整接入指南与 Node.js/Java/Python 验签示例。"},
            new String[]{"开放 API 接入与调试", "开放API,openapi,open-api,AppKey,appKey,AppSecret,appSecret,凭据,X-App-Key,X-Timestamp,X-Nonce,X-Signature,X-Request-Id,签名,HMAC,在线调试,接口文档,限流,QPS,配额,幂等,40101,42901",
                    "开放 API 位于「系统 → 开放 API」（/system/openapi，权限 openapi:manage，默认仅管理员拥有），页面含凭据管理、接口文档、在线调试三个标签页，面向外部下游系统提供只读 REST 接口（拉取方式，与 Webhook 推送互补），网关前缀 /open-api/v1，不开放给内网 JWT 用户，仅由 OpenApiAuthFilter 按 API Key + HMAC 签名守卫。"
                            + "凭据管理：新建凭据需填名称，可设 QPS 限制（1~10000，默认 10）、调用配额（默认 0 表示不限）、过期时间；系统生成 App Key（ak_ 开头）与 App Secret（sk_ 开头），App Secret 仅在创建或重置时一次性明文展示，列表与日志永不回显，加密存储（依赖 SDP_CRYPTO_KEY）；支持编辑名称/QPS/配额/过期时间、启停、重置密钥（旧密钥立即失效）、删除，操作均写审计（module=openapi）。"
                            + "签名规范：每个请求必须携带 X-App-Key、X-Timestamp（毫秒时间戳，允许偏差 ±300 秒）、X-Nonce（随机串，300 秒内不可重复防重放）、X-Signature；可选 X-Request-Id 为幂等键，相同请求 24 小时内直接回放首次响应。"
                            + "待签名字符串 canonicalString 由 method、path、timestamp、nonce、sha256Hex(rawBody) 依次用换行符拼接；X-Signature = hex(HMAC_SHA256(AppSecret, canonicalString))。path 为不含查询串的请求路径（如 /open-api/v1/demands），GET 请求 rawBody 为空字符串，其 SHA-256 为 e3b0c442...b855。"
                            + "端点清单（均 GET）：/open-api/v1/demands 分页查询采集需求（page、pageSize、status、keyword）；/open-api/v1/demands/{demandId} 需求详情（含字段清单、映射、结果表）；/open-api/v1/results 分页查询采集结果（必填 demandId，支持 keyset 游标 lastTime、lastId，可选 tableKey、start、end、pageSize）；/open-api/v1/quality/latest 最近批次质量（必填 demandId）；/open-api/v1/quality/rules 质量规则（可选 demandId）；/open-api/v1/jobs/{jobId} 任务详情；/open-api/v1/jobs/{jobId}/logs 任务执行日志（page、pageSize），pageSize 上限 200。"
                            + "错误码：40001 参数校验失败；40101 缺少签名头/凭据无效/时间戳超窗/Nonce 重放/签名不匹配/凭据过期；40301 凭据已停用；40401 资源不存在；42901 超出 QPS 限制或调用配额已用尽；50001 服务内部错误。"
                            + "接口文档标签页展示签名规范、请求头、端点、错误码及 cURL/JavaScript/Python 示例；在线调试标签页选择凭据与接口路径（支持路径占位参数如 {demandId} 填写替换，查询参数可模板填充后手动修改），由服务端用已保存凭据的密钥签名后实际请求开放 API 网关（目标基址来自 SDP_OPENAPI_DEBUG_BASE_URL，默认 http://127.0.0.1:8080 即容器内自连），返回请求头、状态码、响应体与耗时并记录审计。调试路径必须以 /open-api/ 开头，方法限 GET/POST/PUT/DELETE/PATCH。"
                            + "部署后在线调试失败的常见原因：SDP_OPENAPI_DEBUG_BASE_URL 被改成不可达地址（容器内应保持 http://127.0.0.1:8080）；Nginx 未配置 /open-api/ 反向代理导致外部无法直接访问开放 API；SDP_CRYPTO_KEY 变更导致凭据密钥解密失败；调试 path 带查询串导致签名不一致（path 不含 ? 及之后参数）；凭据已停用/过期、超出 QPS 或配额、X-Request-Id 幂等键复用。"},
            new String[]{"企业 SSO 接入", "SSO,单点登录,OIDC,IdP,授权码,authorizeUrl,tokenUrl,userInfoUrl,clientId,clientSecret,roleMap,autoProvision,defaultRole,redirect_uri,state,SAML,单点登出,回调地址",
                    "企业 SSO 接入位于「系统 → SSO 接入」（/system/sso，仅管理员 ROLE_ADMIN 可见与维护，管理端接口 /api/v1/sso/** 需 ROLE_ADMIN；登录入口接口 /api/v1/auth/sso/** 公开）。当前仅支持 OIDC 授权码流程，SAML 为配置占位（在线登录暂未开放）；SSO 登录与本地账号密码登录并存可切换，所有管理操作与登录写审计（module=auth）。"
                            + "配置步骤：1) 向企业 IdP 申请 OIDC 客户端，获取 Client ID、Client Secret 以及 authorizeUrl 授权端点、tokenUrl 令牌端点、userInfoUrl 用户信息端点；"
                            + "2) 新增提供方：填提供方名称、协议类型 OIDC、Issuer、Client ID、Client Secret（加密存储且列表不回显，编辑时留空表示保持原密钥不变）、启用开关与扩展配置 JSON，弹窗提供「填入 OIDC 模板」与「填入角色映射示例」；启用 OIDC 必须配置 authorizeUrl、tokenUrl、userInfoUrl，否则保存或启用被拦截；"
                            + "3) 登记回调地址：格式为站点 origin + /sso-callback/ + providerId（前端路由 /sso-callback/:providerId），providerId 保存时生成（sso_ 开头），保存后在列表底部与编辑弹窗显示；需把该地址登记为 IdP 的 redirect_uri，协议、域名、端口、路径必须完全一致；"
                            + "4) 启用后登录页「企业单点登录」展示入口（公开接口 GET /api/v1/auth/sso/providers 仅返回已启用提供方的 providerId、providerName、providerType），点击后跳转 IdP 授权并在回调页完成登录。"
                            + "扩展配置字段：authorizeUrl 授权端点（必填）、tokenUrl 令牌端点（必填）、userInfoUrl 用户信息端点（必填）、scope 授权范围默认 openid profile email、usernameClaim 用户名 claim 默认 preferred_username、defaultRole 自动建号默认角色 ID（默认 r_submitter）、autoProvision 是否自动建号（默认 true）、roleMap 角色映射对象（IdP 角色/组 → 平台角色 ID）、logoutUrl 单点登出地址、redirectUrl 备用回调地址。"
                            + "登录流程：POST /api/v1/auth/sso/{providerId}/authorize 生成随机 state（Redis 存储 sdp:sso:state:{state}，10 分钟有效且一次性消费，Redis 不可用降级进程内缓存）并返回拼接好的 authorizeUrl（response_type=code、client_id、redirect_uri、scope、state），浏览器整页跳转 IdP；"
                            + "IdP 回调 /sso-callback/:providerId 后前端调用 GET /api/v1/auth/sso/{providerId}/callback（code、state），后端校验 state 归属与有效期后以 application/x-www-form-urlencoded POST tokenUrl（grant_type=authorization_code、code、client_id、client_secret、redirect_uri，连接超时 5 秒、请求超时 10 秒）换取 access_token，再携带 Bearer access_token GET userInfoUrl。"
                            + "账号与角色：用户名按 usernameClaim（默认 preferred_username）取值，依次回退 preferred_username、username、email、sub，缺失报「SSO 用户信息缺少用户名标识」；sso_subject = {providerId}:{sub 或 username}，先按 sso_subject 再按 username 匹配本地账号；未匹配且 autoProvision=true 时自动建号（随机密码不可本地登录、用户名重名加 _1/_2 后缀、姓名取 name/nickname/preferred_username/username，审计 sso_provision），autoProvision=false 时提示「SSO 账号尚未开通，请联系管理员」；已有本地账号首次 SSO 登录会绑定 sso_subject，已停用账号拒绝登录；"
                            + "角色仅在自动建号时分配：读取用户信息 roles（其次 groups，数组或逗号/空白分隔）按顺序匹配 roleMap 中角色 ID 存在者 → 未命中用 defaultRole（默认 r_submitter）→ 再不可用回退系统第一个角色；"
                            + "成功后签发平台 JWT（有效期同本地登录，由 JWT_EXPIRE_MINUTES 决定），写审计 sso_login；单点登出接口 GET /api/v1/auth/sso/{providerId}/logout-url（配置 logoutUrl 时返回带 post_logout_redirect_uri 的地址，未配置则仅清除本地登录态）。"
                            + "常见排查：登录页无入口说明提供方未启用；IdP 报 redirect_uri 不合法检查回调地址与浏览器 origin 是否一致；state 校验失败或过期说明超时（10 分钟）、重复刷新或跨实例时 Redis 不可用；换取令牌失败检查 Client ID/Secret、tokenUrl 可达性与 IdP 返回的 error_description；变更 SDP_CRYPTO_KEY 后 clientSecret 无法解密需重新填写；SAML 提供方无法在线登录。页面「使用说明」标签页有完整文档。"},
            new String[]{"血缘与影响分析", "血缘,lineage,影响分析,impact,上下游,资产,数据护照,get_lineage_impact",
                    "血缘数据存于 data_lineage（line_type、src_asset/src_field、dst_asset/dst_field、demand_id、job_id、batch_no、transform_ref），资产元数据存于 metadata_asset；"
                            + "治理血缘页（/governance/lineage）可查看与同步血缘。get_lineage_impact 支持按 assetId（资产ID）或 demandId（需求ID）分析 upstream/downstream/both 方向（默认 both，最大深度 6），"
                            + "返回上下游节点/边、受影响需求（impactedDemands）与任务（impactedJobs）、风险提示与影响建议；只读，不修改血缘。"},
            new String[]{"质量规则与阈值", "质量规则,quality_rule,阈值,权重,处置动作,告警,隔离,阻断,update_quality_rule,quality_rule_advice",
                    "质量规则存于 quality_rule（rule_id、demand_id 空为全局、field_name、rule_type、rule_expr JSON、action、weight 0~1、status）；"
                            + "rule_type 可选：完整性/唯一性/有效性/一致性/及时性/波动性；action 可选：告警/隔离/阻断；status 可选：启用/停用；"
                            + "质量治理页（/governance/quality）可新建/编辑/启停规则、批次复算与隔离放行；quality_rule_advice 只读给出阈值与规则建议；"
                            + "update_quality_rule 为高危写工具，需用户在确认卡片确认后更新规则字段（fieldName/ruleType/ruleExpr/action/weight/status），并写入质量规则审计；"
                            + "全局质量阈值（sdp.worker.quality-threshold，默认 90）属于部署配置，AI 无法在线修改。"}
    );

    private DemandApi.Snapshot requireDemand(String demandId) {
        if (!StringUtils.hasText(demandId)) {
            throw BizException.badRequest("demandId 不能为空");
        }
        DemandApi.Snapshot snap = demandApi.load(demandId.trim());
        if (snap == null) {
            throw BizException.notFound("需求不存在：" + demandId);
        }
        return snap;
    }

    /** 基于样例值推断字段画像：类型取自原值，样例值取强制脱敏后的值并截断。 */
    private List<Map<String, Object>> buildFieldProfiles(List<Map<String, Object>> rows) {
        Map<String, Map<String, Object>> profiles = new LinkedHashMap<>();
        int limit = Math.min(rows.size(), SAMPLE_ROW_LIMIT);
        for (int r = 0; r < limit; r++) {
            Map<String, Object> orig = rows.get(r);
            if (orig == null || orig.isEmpty()) {
                continue;
            }
            Map<String, Object> masked = maskingService.maskForAgent(orig);
            for (Map.Entry<String, Object> e : masked.entrySet()) {
                String name = e.getKey();
                if (profiles.size() >= SAMPLE_FIELD_LIMIT && !profiles.containsKey(name)) {
                    continue;
                }
                Map<String, Object> profile = profiles.computeIfAbsent(name, k -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", k);
                    m.put("dataType", "字符串");
                    m.put("sample", null);
                    m.put("sensitiveType", maskingService.sensitiveTypeOf(k));
                    m.put("securityLevel", maskingService.levelOfField(k));
                    return m;
                });
                Object origValue = orig.get(name);
                if (profile.get("sample") == null && e.getValue() != null) {
                    profile.put("sample", truncateSample(e.getValue()));
                    profile.put("dataType", inferDataType(origValue));
                }
            }
        }
        return new ArrayList<>(profiles.values());
    }

    /**
     * 字段类型别名归一：需求登记前端口径为 字符串/整数/小数/日期/布尔，
     * AI 草稿校验与执行引擎（FieldMappingEngine）口径为 字符串/整型/浮点/日期/布尔，
     * 为避免存量需求（整数/小数）的映射草稿被误判为不合法，入口统一归一。
     */
    private String normalizeDataType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "字符串";
        }
        String t = raw.trim();
        return switch (t.toLowerCase()) {
            case "整数", "int", "integer", "long" -> "整型";
            case "小数", "浮点数", "浮点型", "float", "double", "decimal", "number", "numeric" -> "浮点";
            default -> t;
        };
    }

    private String inferDataType(Object v) {
        if (v == null) {
            return "字符串";
        }
        if (v instanceof Boolean) {
            return "布尔";
        }
        if (v instanceof Number n) {
            return (n instanceof java.math.BigDecimal || n instanceof Double || n instanceof Float)
                    ? "浮点" : "整型";
        }
        if (v instanceof java.util.Date || v instanceof java.time.temporal.Temporal
                || v instanceof Timestamp) {
            return "日期";
        }
        String s = String.valueOf(v).trim();
        if (s.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return "日期";
        }
        if (s.matches("-?\\d+")) {
            return "整型";
        }
        if (s.matches("-?\\d+\\.\\d+")) {
            return "浮点";
        }
        return "字符串";
    }

    private Object truncateSample(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[] bytes) {
            return "[binary " + bytes.length + " bytes]";
        }
        String text = String.valueOf(value);
        return text.length() > SAMPLE_VALUE_MAX_LEN ? text.substring(0, SAMPLE_VALUE_MAX_LEN) + "…" : text;
    }

    /** 异常信息脱敏：避免 JDBC 异常把明文密码/令牌带入 fieldsNote。 */
    private String sanitizeError(String message, Map<String, Object> cfg) {
        String text = message == null ? "unknown error" : message;
        if (cfg != null) {
            for (Map.Entry<String, Object> e : cfg.entrySet()) {
                if (e.getValue() instanceof String secret && !secret.isBlank()
                        && (SECRET_CONFIG_KEYS.contains(e.getKey()) || e.getKey().toLowerCase().contains("secret")
                        || e.getKey().toLowerCase().contains("password") || e.getKey().toLowerCase().contains("token"))) {
                    text = text.replace(secret, "***");
                }
            }
        }
        return text.length() > 180 ? text.substring(0, 180) + "…" : text;
    }

    private Map<String, Object> traceResult(AgentTrace t, boolean deduplicated) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("traceStepId", t.getTraceStepId());
        result.put("traceId", t.getTraceId());
        result.put("seq", t.getSeq());
        result.put("stage", t.getStage());
        result.put("deduplicated", deduplicated);
        return result;
    }

    private Map<String, Object> scriptDraftResult(String scriptId, String demandId, String status,
                                                  String contentHash, int version, boolean deduplicated) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scriptId", scriptId);
        result.put("demandId", demandId);
        result.put("status", status);
        result.put("contentHash", contentHash);
        result.put("version", version);
        result.put("deduplicated", deduplicated);
        return result;
    }

    private Map<String, Object> parseJson(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化失败", e);
        }
    }

    private String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("计算 content_hash 失败", e);
        }
    }

    private String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
