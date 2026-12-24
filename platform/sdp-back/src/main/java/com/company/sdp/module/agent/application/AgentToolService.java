package com.company.sdp.module.agent.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.integration.datasource.SourceAdapterFactory;
import com.company.sdp.integration.datasource.impl.DbSourceAdapter;
import com.company.sdp.module.agent.dto.AiToolRequests;
import com.company.sdp.module.agent.entity.AgentTrace;
import com.company.sdp.module.agent.mapper.AgentTraceMapper;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.dto.DemandDTO;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m2source.application.SourceAppService;
import com.company.sdp.module.m2source.dto.SourceDTO;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m8schedule.application.JobAppService;
import com.company.sdp.module.m8schedule.dto.JobDTO;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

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
    private final JobAppService jobAppService;
    private final AgentTraceMapper traceMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate bizJdbc;
    private final JdbcTemplate resultJdbc;
    private final MaskingService maskingService;
    private final DbSourceAdapter dbSourceAdapter;
    private final SourceAdapterFactory adapterFactory;
    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    private final long dailyTokenLimit;

    /** Redis 不可用时的本地配额降级计数（单实例生效） */
    private final Map<String, Long> localQuota = new ConcurrentHashMap<>();

    public AgentToolService(DemandApi demandApi, DemandAppService demandAppService,
                           SourceAppService sourceAppService, JobAppService jobAppService,
                           AgentTraceMapper traceMapper,
                           AuditService auditService, ObjectMapper objectMapper,
                           @Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc,
                           @Qualifier("resultJdbcTemplate") JdbcTemplate resultJdbc,
                           MaskingService maskingService, DbSourceAdapter dbSourceAdapter,
                           SourceAdapterFactory adapterFactory,
                           @Qualifier("stringRedisTemplate") StringRedisTemplate redisTemplate,
                           @Value("${sdp.redis.enabled:true}") boolean redisEnabled,
                           @Value("${sdp.agent-tools.daily-token-limit:200000}") long dailyTokenLimit) {
        this.demandApi = demandApi;
        this.demandAppService = demandAppService;
        this.sourceAppService = sourceAppService;
        this.jobAppService = jobAppService;
        this.traceMapper = traceMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.bizJdbc = bizJdbc;
        this.resultJdbc = resultJdbc;
        this.maskingService = maskingService;
        this.dbSourceAdapter = dbSourceAdapter;
        this.adapterFactory = adapterFactory;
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
                    + "job_status AS jobStatus, last_exec_status AS lastExecStatus, last_exec_time AS lastExecTime, "
                    + "exec_type_default AS execTypeDefault FROM collect_job WHERE demand_id = ? AND is_deleted = 0 "
                    + "ORDER BY create_time DESC LIMIT 20", demandId);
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
                        + "trace_id AS traceId, batch_no AS batchNo, start_time AS startTime, end_time AS endTime, "
                        + "duration, row_count AS rowCount, exec_status AS execStatus, exec_type AS execType, "
                        + "trigger_type AS triggerType, error_msg AS errorMsg FROM job_exec_log "
                        + "WHERE job_id = ? ORDER BY start_time DESC LIMIT 1", jobId);
            } else {
                rows = resultJdbc.queryForList("SELECT log_id AS logId, job_id AS jobId, demand_id AS demandId, "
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
     * DB 来源限时 5s 查询少量样例行，样例值经 MaskingService.maskForAgent 强制脱敏（不看角色豁免）。
     */
    public Map<String, Object> loadSourceSchema(String sourceId) {
        DataSourceEntity raw = sourceAppService.require(sourceId);
        DataSourceEntity view = sourceAppService.get(sourceId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceId", view.getSourceId());
        result.put("sourceName", view.getSourceName());
        result.put("sourceType", view.getSourceType());
        result.put("connConfig", parseJson(view.getConnConfig()));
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
                cfg = sourceAppService.decryptConfig(raw.getConnConfig());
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
                cfg = sourceAppService.decryptConfig(raw.getConnConfig());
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
            return scriptDraftResult(String.valueOf(row.get("script_id")), demandId,
                    String.valueOf(row.get("status")), contentHash,
                    ((Number) row.get("version")).intValue(), true);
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
        return scriptDraftResult(scriptId, demandId, STATUS_DRAFT, contentHash, version, false);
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
            if (resultField == null) {
                issues.add(prefix + ".resultField 不能为空");
            } else if (!seenResultFields.add(resultField)) {
                issues.add(prefix + ".resultField 重复：" + resultField);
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
            row.put("tableKey", DemandApi.normalizeTableKey(m.tableKey()));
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
                bizJdbc.update("UPDATE custom_script SET status = ?, update_time = NOW(3) "
                        + "WHERE script_id = ? AND status = ?", STATUS_PENDING_APPROVAL, bizId, STATUS_DRAFT);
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
                result = loadSourceSchema(requireArg(args, "sourceId"));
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
            case "quality_overview" -> {
                requirePermission("quality:view");
                result = qualityOverview(args);
            }
            case "alert_overview" -> {
                requirePermission("monitor:view");
                result = alertOverview(args);
            }
            case "audit_summary" -> {
                requirePermission("audit:view");
                result = auditSummary(args);
            }
            case "search_knowledge" -> result = searchKnowledge(args);
            default -> throw BizException.badRequest("未知工具：" + tool);
        }
        String bizId = traceId;
        if (result != null) {
            for (String key : List.of("demandId", "sourceId", "jobId", "draftId", "scriptId")) {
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
            if (resultField.length() > 64) {
                throw BizException.badRequest("目标字段「" + resultField + "」超过 64 个字符");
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
            item.setBizMeaning(bizMeaning);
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

    private Map<String, Object> testSource(Map<String, Object> args) {
        String sourceId = requireArg(args, "sourceId");
        Map<String, Object> tested = sourceAppService.test(sourceId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceId", sourceId);
        out.putAll(tested);
        return out;
    }

    /** 高危：关联需求与数据源（仅「开发中」且未绑定）。 */
    private Map<String, Object> bindDemandSource(Map<String, Object> args) {
        String demandId = requireArg(args, "demandId");
        String sourceId = requireArg(args, "sourceId");
        demandAppService.bindSource(demandId, sourceId);
        DemandApi.Snapshot snap = demandApi.load(demandId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("demandId", demandId);
        out.put("sourceId", sourceId);
        if (snap != null) {
            out.put("sourceType", snap.sourceType());
            out.put("status", snap.status());
        }
        out.put("note", "需求已关联数据源；下一步可用 update_technical_mappings 补全字段映射");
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
            merged.put(m.resultField().toLowerCase(Locale.ROOT), item);
        }
        int touched = 0;
        for (Object o : incomingList) {
            if (!(o instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> im = castMap(rawMap);
            String rf = argStr(im, "resultField");
            if (rf == null) {
                throw BizException.badRequest("mappings 项缺少 resultField");
            }
            DemandDTO.FieldItem target = merged.get(rf.toLowerCase(Locale.ROOT));
            if (target == null) {
                throw BizException.badRequest("目标字段不存在：" + rf);
            }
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
                target.setBizMeaning(argStr(im, "bizMeaning"));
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

    /** 高危：创建采集任务（需求须已关联数据源且映射完整，Cron 合法）。 */
    private Map<String, Object> createJob(Map<String, Object> args) {
        JobDTO dto = new JobDTO();
        dto.setDemandId(requireArg(args, "demandId"));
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
                + "source_id AS sourceId, cron_expr AS cronExpr, job_status AS jobStatus, "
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
                    + "s.status AS status, s.update_time AS updateTime FROM custom_script s "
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
        int topK = clamp(argInt(args, "topK", 3), 1, 5);
        String q = query == null ? "" : query;
        List<Map<String, Object>> scored = new ArrayList<>();
        for (String[] item : PLATFORM_KNOWLEDGE) {
            String text = item[0] + " " + item[1] + " " + item[2];
            int score = 0;
            for (int i = 0; i < q.length() - 1; i++) {
                String gram = q.substring(i, i + 2).trim();
                if (!gram.isEmpty() && text.contains(gram)) {
                    score += 2;
                }
            }
            for (String kw : item[1].split(",")) {
                if (StringUtils.hasText(kw) && q.contains(kw.trim())) {
                    score += 5;
                }
            }
            if (score > 0 || q.isEmpty()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("title", item[0]);
                m.put("content", item[2]);
                m.put("score", score);
                scored.add(m);
            }
        }
        scored.sort((a, b) -> Integer.compare((Integer) b.get("score"), (Integer) a.get("score")));
        List<Map<String, Object>> top = scored.size() > topK ? new ArrayList<>(scored.subList(0, topK)) : scored;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", q);
        out.put("items", top);
        out.put("note", top.isEmpty() ? "知识库未命中，可换个关键词（如：主流程、数据源、技术映射、任务、权限、Webhook、开放 API）" : "");
        return out;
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
                            + "3) 采集执行者关联已有数据源（仅开发中且未绑定时，绑定后状态「采集中」）；4) 补全技术映射（每个字段需 sourceField 或 defaultValue，需提交全量字段）；"
                            + "5) 创建采集任务（需映射完整且 Cron 合法，创建后需求进入「已完成」）；6) 手动触发任务执行，查看结果表、质量与告警。"},
            new String[]{"角色与权限", "角色,权限,提交者,执行者,治理者,审核者,管理员,RBAC",
                    "角色：需求提交者（注册/编辑/查重需求，查看审批与结果）、采集执行者（管理数据源/关联需求/补全技术映射/建任务/触发执行/查看结果、质量、告警）、"
                            + "数据治理者（质量规则与批次治理、血缘、脱敏、审计）、审核者（需求与脚本/映射草案审批、审计与质量只读）、管理者（全部权限）。AI 工具按当前登录用户的真实权限校验，越权会被拒绝。"},
            new String[]{"数据源类型与配置", "数据源,DB,API,FILE,SERVICE,连接配置,connConfig",
                    "支持 DB/API/FILE/SERVICE。DB 连接配置常用 url、username、password、sql；API 常用 url 或 baseUrl+listPath；"
                            + "FILE 常用 path（本地目录）、delimiter、encoding、hasHeader；SERVICE 需 baseUrl、endpoint、resultTable 或 resultTables、incrementalColumn。密码类凭据加密存储，AI 只看到脱敏值，创建数据源后建议先做 test_source 连通性测试。"},
            new String[]{"技术映射补全", "技术映射,映射,sourceField,defaultValue,resultField,tableKey",
                    "技术映射在需求审核通过后由执行者补全：每个字段必须填 sourceField 或 defaultValue；结果表已有数据时不允许调整 tableKey；"
                            + "修改源字段或 tableKey 会同步重建结果表并重置关联任务水位。update_technical_mappings 支持只提交要修改的字段，工具层会与现有映射合并后全量提交。"},
            new String[]{"采集任务与调度", "任务,Cron,调度,触发,dependsOn,DAG",
                    "采集任务使用 Quartz Cron（6/7 位，如 0 0/10 * * * ?）；创建前置：需求已关联数据源、技术映射完整、依赖任务存在且无环；新建任务默认「停用」（不参与定时调度）；"
                            + "手动触发不受启停限制，需 job:run 权限；同数据源或同需求的并发调度可能产生冲突，可在调度时间轴查看。"},
            new String[]{"采集结果与质量", "结果,结果表,质量,质量分,批次,quality_result,result_table_meta",
                    "采集结果物理表按需求分表（默认表 r_<demandId 小写>，数据服务多结果表按 tableKey 分子表）；result_table_meta 记录累计行数、最近批次和最近采集时间；"
                            + "quality_result 按批次记录 total_count/pass_count/fail_count/score/batch_passed，可用 quality_overview 查看通过率与失败批次。"},
            new String[]{"告警与监控", "告警,监控,alert_record,认领,关闭",
                    "告警记录存于 alert_record，level 为 P0/P1/P2 等级，handle_status 表示处理状态（待处理/处理中/已关闭等）；"
                            + "执行者可查看、认领和关闭本人任务的告警；告警规则由管理者或治理者维护。"},
            new String[]{"审批中心", "审批,审批流,DEMAND,SCRIPT,MAPPING,审核",
                    "审批中心统一处理三类待办：DEMAND（待审核需求）、SCRIPT（待审批脚本草案）、MAPPING（待审批映射草案）。"
                            + "需求审批通过进入「开发中」；脚本审批通过变为「已生效」；映射草案审批通过变为「已通过」。审批决策写入 approval_record 并记审计。"},
            new String[]{"审计与合规", "审计,audit_log,合规,脱敏,导出",
                    "audit_log 记录模块/动作/业务对象/操作人/详情，按时间分区并在线保留 6 个月；脱敏规则控制敏感字段展示与导出；"
                            + "结果导出需 result:export 权限。AI 执行的每个工具调用同样写入审计（module=agent, action=tool.<name>）。"},
            new String[]{"AI 助手能力与安全", "AI,助手,工作台,抽屉,工具,确认,高危",
                    "AI 助手提供独立工作台（/ai）和全局右侧抽屉，按角色提供技能。可查询需求/数据源/任务/执行/结果/质量/告警/审批/审计/平台知识；"
                            + "创建需求、创建数据源、关联数据源、补全映射、创建任务、触发任务为高危操作，必须经用户在界面二次确认后执行，并记录审计；AI 只按当前用户权限操作，不会泄露凭据明文。"},
            new String[]{"数据源样例字段", "样例,字段,schema,脱敏,get_source_schema",
                    "get_source_schema 会读取数据源配置并对 DB/FILE/API 类型拉取少量样例行，推断字段名与数据类型，样例值经 MaskingService 强制脱敏（敏感字段按规则打码），用于设计字段映射。"},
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
                            + "常见排查：登录页无入口说明提供方未启用；IdP 报 redirect_uri 不合法检查回调地址与浏览器 origin 是否一致；state 校验失败或过期说明超时（10 分钟）、重复刷新或跨实例时 Redis 不可用；换取令牌失败检查 Client ID/Secret、tokenUrl 可达性与 IdP 返回的 error_description；变更 SDP_CRYPTO_KEY 后 clientSecret 无法解密需重新填写；SAML 提供方无法在线登录。页面「使用说明」标签页有完整文档。"}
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
