package com.company.sdp.module.m4script.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.Ids;
import com.company.sdp.module.agent.application.AgentProxyService;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2credential.application.SandboxCredentialVault;
import com.company.sdp.module.m4script.domain.ScriptPolicy;
import com.company.sdp.module.m4script.domain.ScriptStaticChecker;
import com.company.sdp.module.m4script.dto.ScriptDtos;
import com.company.sdp.module.m4script.infrastructure.SandboxClient;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 迭代四 M4.1：脚本工作台服务。
 * 生命周期：草稿 →（静态安全检查/试运行）→ 提交审批（门禁：检查通过且哈希一致）→ 审核通过生效 → 可停用/版本回滚。
 * 红线：生成即草稿、人工在环、审批后执行、沙箱隔离执行、脚本不携带明文凭据。
 */
@Slf4j
@Service
public class ScriptService {

    private static final Set<String> LANGUAGES = Set.of("python", "javascript");
    private static final Set<String> SOURCE_TYPES = Set.of("manual", "ai_generated", "imported");
    private static final Set<String> CHECK_SOURCES = Set.of("workbench", "approval", "agent");
    private static final Pattern HOST_PATTERN = Pattern.compile("^(\\*\\.)?[a-z0-9]([a-z0-9.-]*[a-z0-9])?$");
    private static final int MAX_SCRIPT_BYTES = 65536;
    private static final int MAX_LIST_ITEMS = 50;
    private static final int MAX_INPUT_ROWS = 200;
    private static final int DEFAULT_TIMEOUT_MS = 30000;
    private static final int MIN_TIMEOUT_MS = 1000;
    private static final int MAX_TIMEOUT_MS = 120000;
    private static final int DRY_RUN_LOAD_ROWS = 200;
    /** 凭据绑定键：仅保存凭证ID（不含明文），变更计入 materialChange。 */
    private static final String CREDENTIAL_REF_KEY = "credential_ref";
    /** 凭据租约有效期 = 任务超时 + 余量（沙箱侧另有上限夹紧）。 */
    private static final long CREDENTIAL_TTL_MARGIN_MS = 30000L;

    private static final String SELECT_SCRIPT = "SELECT s.script_id AS scriptId, s.demand_id AS demandId, "
            + "d.demand_name AS demandName, s.name, s.description, s.language, s.source_type AS sourceType, "
            + "s.content, s.content_hash AS contentHash, s.version, s.owner_id AS ownerId, "
            + "u.real_name AS ownerName, s.dependency_manifest AS dependencyManifest, "
            + "s.network_whitelist AS networkWhitelist, s.params, s.timeout_ms AS timeoutMs, s.status, "
            + "s.last_check_status AS lastCheckStatus, s.last_check_hash AS lastCheckHash, "
            + "s.last_check_time AS lastCheckTime, s.last_check_summary AS lastCheckSummary, "
            + "s.approved_version AS approvedVersion, s.approved_hash AS approvedHash, "
            + "s.approved_time AS approvedTime, s.create_time AS createTime, s.update_time AS updateTime "
            + "FROM custom_script s LEFT JOIN collect_demand d ON d.demand_id = s.demand_id "
            + "LEFT JOIN sys_user u ON u.user_id = s.owner_id ";

    private static final String SELECT_RUN = "SELECT r.run_id AS runId, r.script_id AS scriptId, "
            + "r.content_hash AS contentHash, r.runtime, r.mode, r.task_id AS taskId, r.status, "
            + "r.error_code AS errorCode, r.error_message AS errorMessage, r.row_count AS rowCount, "
            + "r.duration_ms AS durationMs, r.schema_json AS schemaJson, r.preview_json AS previewJson, "
            + "r.warnings_json AS warningsJson, r.artifact_json AS artifactJson, r.input_row_count AS inputRowCount, "
            + "r.operator_id AS operatorId, u.real_name AS operatorName, r.create_time AS createTime, "
            + "r.update_time AS updateTime FROM script_test_run r LEFT JOIN sys_user u ON u.user_id = r.operator_id ";

    private final JdbcTemplate bizJdbc;
    private final ObjectMapper objectMapper;
    private final ScriptStaticChecker checker;
    private final SandboxExecutionService sandbox;
    private final AuditService auditService;
    private final AgentProxyService agentProxyService;
    private final SandboxCredentialVault credentialVault;

    public ScriptService(@Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc, ObjectMapper objectMapper,
                         ScriptStaticChecker checker, SandboxExecutionService sandbox, AuditService auditService,
                         AgentProxyService agentProxyService, SandboxCredentialVault credentialVault) {
        this.bizJdbc = bizJdbc;
        this.objectMapper = objectMapper;
        this.checker = checker;
        this.sandbox = sandbox;
        this.auditService = auditService;
        this.agentProxyService = agentProxyService;
        this.credentialVault = credentialVault;
    }

    // ------------------------------------------------------------------ 查询

    public List<Map<String, Object>> list(String keyword, String status, String demandId) {
        StringBuilder sql = new StringBuilder("SELECT s.script_id AS scriptId, s.demand_id AS demandId, "
                + "d.demand_name AS demandName, s.name, s.description, s.language, s.source_type AS sourceType, "
                + "s.version, s.status, s.owner_id AS ownerId, u.real_name AS ownerName, "
                + "s.dependency_manifest AS dependencyManifest, s.network_whitelist AS networkWhitelist, "
                + "s.content_hash AS contentHash, s.timeout_ms AS timeoutMs, "
                + "s.last_check_status AS lastCheckStatus, s.last_check_hash AS lastCheckHash, "
                + "s.last_check_time AS lastCheckTime, s.last_check_summary AS lastCheckSummary, "
                + "s.approved_version AS approvedVersion, s.approved_time AS approvedTime, "
                + "s.create_time AS createTime, s.update_time AS updateTime "
                + "FROM custom_script s LEFT JOIN collect_demand d ON d.demand_id = s.demand_id "
                + "LEFT JOIN sys_user u ON u.user_id = s.owner_id WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(keyword)) {
            sql.append(" AND (s.name LIKE ? OR s.script_id LIKE ? OR s.demand_id LIKE ? OR d.demand_name LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (StringUtils.hasText(status)) {
            sql.append(" AND s.status = ?");
            args.add(status.trim());
        }
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND s.demand_id = ?");
            args.add(demandId.trim());
        }
        sql.append(" ORDER BY s.update_time DESC LIMIT 300");
        return bizJdbc.queryForList(sql.toString(), args.toArray()).stream()
                .map(r -> toView(r, false)).toList();
    }

    public Map<String, Object> detail(String scriptId) {
        Map<String, Object> row = requireRow(scriptId);
        Map<String, Object> out = toView(row, true);
        out.put("recentRuns", runs(scriptId, 5));
        out.put("latestCheck", latestCheckReport(scriptId));
        out.put("credentialSummary", credentialVault.trySummary(strOrNull(out.get("credentialRef"))));
        return out;
    }

    /** 脚本工作台「绑定凭证」选择器（仅摘要，不含明文；需 script:view）。 */
    public List<Map<String, Object>> bindableCredentials(int limit) {
        return credentialVault.bindableSummaries(limit);
    }

    public Map<String, Object> runtimeInfo() {
        Map<String, Object> sandboxHealth = sandbox.health();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sandbox", sandboxHealth);
        out.put("sandboxEnabled", sandbox.enabled());
        out.put("available", Boolean.TRUE.equals(sandboxHealth.get("available")));
        out.put("dependencyWhitelist", ScriptPolicy.dependencyWhitelist());
        List<Map<String, Object>> languages = new ArrayList<>();
        Map<String, Object> py = new LinkedHashMap<>();
        py.put("language", "python");
        py.put("runtime", ScriptPolicy.RUNTIME_PYTHON);
        languages.add(py);
        Map<String, Object> js = new LinkedHashMap<>();
        js.put("language", "javascript");
        js.put("runtime", ScriptPolicy.RUNTIME_NODE);
        languages.add(js);
        out.put("languages", languages);
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxScriptBytes", MAX_SCRIPT_BYTES);
        limits.put("maxListItems", MAX_LIST_ITEMS);
        limits.put("maxInputRows", MAX_INPUT_ROWS);
        limits.put("defaultTimeoutMs", DEFAULT_TIMEOUT_MS);
        limits.put("minTimeoutMs", MIN_TIMEOUT_MS);
        limits.put("maxTimeoutMs", MAX_TIMEOUT_MS);
        limits.put("inlineRowLimit", DRY_RUN_LOAD_ROWS);
        out.put("limits", limits);
        out.put("credentialVault", credentialVault.meta());
        return out;
    }

    // ------------------------------------------------------------------ AI 改稿（建议）

    /**
     * AI 改稿：调用 agent-service 对当前脚本内容生成局部改稿建议，返回原文/建议稿/变更说明供工作台 diff 对比。
     * 红线：仅返回建议，不落库、不自动保存、不试运行、不提交审批；采纳与否由人工在 diff 弹窗决定。
     */
    public Map<String, Object> aiRewrite(String scriptId, ScriptDtos.AiRewriteRequest req) {
        Map<String, Object> row = requireRow(scriptId);
        if (req == null) {
            throw BizException.badRequest("请求体不能为空");
        }
        String instruction = trimToNull(req.getInstruction());
        if (instruction == null) {
            throw BizException.badRequest("改稿指令不能为空");
        }
        if (instruction.length() > 2000) {
            throw BizException.badRequest("改稿指令过长（上限 2000 字符）");
        }
        String status = str(row.get("status"));
        if ("待审批".equals(status)) {
            throw BizException.conflict("脚本待审批中不可修改，请等待审核结果或由审核人驳回后再改稿");
        }
        String language = normalizeLanguage(req.getLanguage() != null
                ? req.getLanguage() : str(row.get("language")));
        String originalContent = req.getContent() != null ? req.getContent() : str(row.get("content"));
        if (!StringUtils.hasText(originalContent)) {
            throw BizException.badRequest("脚本内容为空，无法改稿");
        }
        validateContent(originalContent);

        Map<String, Object> suggestion = agentProxyService.rewriteScript(scriptId, language, instruction,
                originalContent);
        String proposed = suggestion.get("proposedContent") instanceof String s && StringUtils.hasText(s)
                ? s : originalContent;
        if (proposed.getBytes(StandardCharsets.UTF_8).length > MAX_SCRIPT_BYTES) {
            throw BizException.badRequest("改稿结果超过脚本大小上限 " + MAX_SCRIPT_BYTES + " 字节，请拆分指令后重试");
        }
        boolean degraded = Boolean.TRUE.equals(suggestion.get("degraded"));
        boolean changed = !proposed.equals(originalContent);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scriptId", scriptId);
        out.put("instruction", instruction);
        out.put("language", language);
        out.put("originalContent", originalContent);
        out.put("proposedContent", proposed);
        out.put("changeNote", suggestion.get("changeNote"));
        out.put("model", suggestion.get("model"));
        out.put("degraded", degraded);
        out.put("degradedReason", suggestion.get("degradedReason"));
        out.put("changed", changed);
        out.put("applied", false);
        auditService.record("script", "ai_rewrite", scriptId,
                "language=" + language + " changed=" + changed + " degraded=" + degraded
                        + " model=" + suggestion.get("model") + " applied=false instruction="
                        + truncate(instruction, 120));
        return out;
    }

    // ------------------------------------------------------------------ 新建 / 更新 / 删除 / 停用

    public Map<String, Object> create(ScriptDtos.ScriptRequest req) {
        if (req == null) {
            throw BizException.badRequest("请求体不能为空");
        }
        String name = trimToNull(req.getName());
        if (name == null) {
            throw BizException.badRequest("脚本名称不能为空");
        }
        if (name.length() > 128) {
            name = name.substring(0, 128);
        }
        String language = normalizeLanguage(req.getLanguage() == null ? "python" : req.getLanguage());
        String content = req.getContent() == null ? "" : req.getContent();
        List<String> deps = normalizeDependencies(req.getDependencyManifest());
        List<String> network = normalizeHosts(req.getNetworkWhitelist());
        Map<String, Object> params = applyCredentialRef(req.getParams(), req.getCredentialRef(), null);
        int timeoutMs = normalizeTimeout(req.getTimeoutMs());
        validateContent(content);
        String demandId = trimToNull(req.getDemandId());
        if (demandId != null) {
            Integer cnt = bizJdbc.queryForObject(
                    "SELECT COUNT(*) FROM collect_demand WHERE demand_id = ? AND is_deleted = 0",
                    Integer.class, demandId);
            if (cnt == null || cnt == 0) {
                throw BizException.notFound("需求不存在：" + demandId);
            }
        }
        String scriptId = Ids.id("SC");
        String contentHash = sha256(content);
        int version = 1;
        if (demandId != null) {
            Integer next = bizJdbc.queryForObject(
                    "SELECT COALESCE(MAX(version), 0) + 1 FROM custom_script WHERE demand_id = ?",
                    Integer.class, demandId);
            version = next == null ? 1 : next;
        }
        String sourceType = normalizeSourceType(req.getSourceType());
        String description = truncate(trimToNull(req.getDescription()), 512);
        String depsJson = deps.isEmpty() ? null : toJson(deps);
        String networkJson = network.isEmpty() ? null : toJson(network);
        String paramsJson = params == null || params.isEmpty() ? null : toJson(params);
        String ownerId = currentUserIdOrNull();

        bizJdbc.update("INSERT INTO custom_script (script_id, demand_id, name, description, language, content, "
                        + "content_hash, version, owner_id, dependency_manifest, network_whitelist, params, timeout_ms, "
                        + "status, source_type, create_time, update_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '草稿', ?, NOW(3), NOW(3))",
                scriptId, demandId, name, description, language, content, contentHash, version, ownerId,
                depsJson, networkJson, paramsJson, timeoutMs, sourceType);
        String note = trimToNull(req.getChangeNote());
        saveVersionSnapshot(scriptId, version, name, language, content, contentHash, depsJson, networkJson,
                paramsJson, timeoutMs, note == null ? "新建脚本" : note, "save", ownerId);
        auditService.record("script", "create", scriptId,
                "name=" + name + " language=" + language + " demandId=" + demandId + " version=" + version);
        return detail(scriptId);
    }

    public Map<String, Object> update(String scriptId, ScriptDtos.ScriptRequest req) {
        if (req == null) {
            throw BizException.badRequest("请求体不能为空");
        }
        Map<String, Object> existing = requireRow(scriptId);
        String status = str(existing.get("status"));
        if ("待审批".equals(status)) {
            throw BizException.conflict("脚本待审批中不可修改，请等待审核结果或由审核人驳回后再修改");
        }
        String name = req.getName() != null ? trimToNull(req.getName()) : str(existing.get("name"));
        if (name == null) {
            throw BizException.badRequest("脚本名称不能为空");
        }
        if (name.length() > 128) {
            name = name.substring(0, 128);
        }
        String language = req.getLanguage() != null
                ? normalizeLanguage(req.getLanguage()) : str(existing.get("language"));
        String content = req.getContent() != null ? req.getContent() : str(existing.get("content"));
        List<String> deps = req.getDependencyManifest() != null
                ? normalizeDependencies(req.getDependencyManifest())
                : parseStrList(existing.get("dependencyManifest"));
        List<String> network = req.getNetworkWhitelist() != null
                ? normalizeHosts(req.getNetworkWhitelist())
                : parseStrList(existing.get("networkWhitelist"));
        Map<String, Object> existingParams = parseJsonObject(existing.get("params"));
        Map<String, Object> params = applyCredentialRef(req.getParams() != null
                ? req.getParams() : existingParams, req.getCredentialRef(), existingParams);
        int timeoutMs = req.getTimeoutMs() != null
                ? normalizeTimeout(req.getTimeoutMs())
                : asInt(existing.get("timeoutMs"), DEFAULT_TIMEOUT_MS);
        String description = req.getDescription() != null
                ? truncate(trimToNull(req.getDescription()), 512)
                : truncate(trimToNull(str(existing.get("description"))), 512);
        validateContent(content);

        String oldHash = str(existing.get("contentHash"));
        String newHash = sha256(content);
        String depsJson = deps.isEmpty() ? null : toJson(deps);
        String networkJson = network.isEmpty() ? null : toJson(network);
        String paramsJson = params == null || params.isEmpty() ? null : toJson(params);
        boolean contentChanged = !newHash.equals(oldHash);
        boolean materialChange = contentChanged
                || !language.equals(str(existing.get("language")))
                || !deps.equals(parseStrList(existing.get("dependencyManifest")))
                || !network.equals(parseStrList(existing.get("networkWhitelist")))
                || timeoutMs != asInt(existing.get("timeoutMs"), DEFAULT_TIMEOUT_MS)
                || !canonicalEquals(strOrNull(existing.get("params")), paramsJson);
        int version = asInt(existing.get("version"), 1);
        if (materialChange) {
            version += 1;
        }
        String nextStatus = status;
        if (materialChange && "已生效".equals(status)) {
            // 已生效脚本内容变更后回到草稿，需重新审批后方可执行
            nextStatus = "草稿";
        }
        StringBuilder sql = new StringBuilder("UPDATE custom_script SET name = ?, description = ?, language = ?, "
                + "content = ?, content_hash = ?, version = ?, dependency_manifest = ?, network_whitelist = ?, "
                + "params = ?, timeout_ms = ?, status = ?, update_time = NOW(3)");
        List<Object> args = new ArrayList<>();
        args.add(name);
        args.add(description);
        args.add(language);
        args.add(content);
        args.add(newHash);
        args.add(version);
        args.add(depsJson);
        args.add(networkJson);
        args.add(paramsJson);
        args.add(timeoutMs);
        args.add(nextStatus);
        if (materialChange) {
            sql.append(", last_check_status = NULL, last_check_hash = NULL, last_check_time = NULL, "
                    + "last_check_summary = NULL");
        }
        sql.append(" WHERE script_id = ?");
        args.add(scriptId);
        bizJdbc.update(sql.toString(), args.toArray());

        if (materialChange) {
            String note = trimToNull(req.getChangeNote());
            if (note == null) {
                note = "保存修改" + (contentChanged ? "（内容变更）" : "（执行配置变更）");
            }
            saveVersionSnapshot(scriptId, version, name, language, content, newHash, depsJson, networkJson,
                    paramsJson, timeoutMs, truncate(note, 512), "save", currentUserIdOrNull());
        }
        auditService.record("script", "update", scriptId,
                "version=" + version + " materialChange=" + materialChange + " status=" + nextStatus);
        return detail(scriptId);
    }

    public void delete(String scriptId) {
        Map<String, Object> row = requireRow(scriptId);
        String status = str(row.get("status"));
        if (!"草稿".equals(status) && !"停用".equals(status)) {
            throw BizException.conflict("仅草稿或停用脚本可删除，当前状态：" + status);
        }
        bizJdbc.update("DELETE FROM custom_script WHERE script_id = ?", scriptId);
        bizJdbc.update("DELETE FROM script_version WHERE script_id = ?", scriptId);
        bizJdbc.update("DELETE FROM script_test_run WHERE script_id = ?", scriptId);
        bizJdbc.update("DELETE FROM script_check_report WHERE script_id = ?", scriptId);
        auditService.record("script", "delete", scriptId, "name=" + row.get("name") + " status=" + status);
    }

    public Map<String, Object> disable(String scriptId) {
        Map<String, Object> row = requireRow(scriptId);
        String status = str(row.get("status"));
        if ("停用".equals(status)) {
            throw BizException.conflict("脚本已停用");
        }
        if (!"已生效".equals(status)) {
            throw BizException.conflict("仅已生效脚本可停用，当前状态：" + status);
        }
        int updated = bizJdbc.update(
                "UPDATE custom_script SET status = '停用', update_time = NOW(3) "
                        + "WHERE script_id = ? AND status = '已生效'", scriptId);
        if (updated == 0) {
            throw BizException.conflict("脚本状态已变更，请刷新后重试");
        }
        auditService.record("script", "disable", scriptId, "version=" + row.get("version"));
        return detail(scriptId);
    }

    // ------------------------------------------------------------------ 静态检查

    public Map<String, Object> checkInline(ScriptDtos.CheckRequest req) {
        if (req == null) {
            throw BizException.badRequest("请求体不能为空");
        }
        String runtime = StringUtils.hasText(req.getRuntime())
                ? ScriptPolicy.runtimeOfLanguage(req.getRuntime())
                : ScriptPolicy.runtimeOfLanguage(req.getLanguage());
        String content = req.getContent() == null ? "" : req.getContent();
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_SCRIPT_BYTES) {
            throw BizException.badRequest("脚本内容超过上限 " + MAX_SCRIPT_BYTES + " 字节");
        }
        ScriptStaticChecker.CheckResult result = checker.check(runtime, content,
                normalizeDependencies(req.getDependencyManifest()), normalizeHosts(req.getNetworkWhitelist()));
        Map<String, Object> out = checkView(result, sha256(content), false);
        out.put("runtime", runtime);
        out.put("checkedAt", LocalDateTime.now());
        return out;
    }

    public Map<String, Object> check(String scriptId, String overrideContent, String source) {
        Map<String, Object> row = requireRow(scriptId);
        String content = overrideContent != null ? overrideContent : str(row.get("content"));
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_SCRIPT_BYTES) {
            throw BizException.badRequest("脚本内容超过上限 " + MAX_SCRIPT_BYTES + " 字节");
        }
        String runtime = ScriptPolicy.runtimeOfLanguage(str(row.get("language")));
        List<String> deps = parseStrList(row.get("dependencyManifest"));
        List<String> network = parseStrList(row.get("networkWhitelist"));
        ScriptStaticChecker.CheckResult result = checker.check(runtime, content, deps, network);
        String hash = sha256(content);
        String storedHash = str(row.get("contentHash"));
        boolean fresh = hash.equals(storedHash);
        Map<String, Object> report = recordCheckReport(scriptId, hash, normalizeCheckSource(source), result, fresh);
        Map<String, Object> out = checkView(result, hash, fresh);
        out.put("reportId", report.get("reportId"));
        out.put("scriptId", scriptId);
        out.put("checkedAt", report.get("createTime"));
        out.put("lastCheckStatus", fresh ? result.status() : row.get("lastCheckStatus"));
        out.put("lastCheckSummary", fresh ? checkSummary(result) : row.get("lastCheckSummary"));
        out.put("checkFresh", fresh);
        auditService.record("script", "check", scriptId,
                "status=" + result.status() + " errors=" + result.errorCount() + " warnings=" + result.warningCount()
                        + " hash=" + shortHash(hash) + " fresh=" + fresh);
        return out;
    }

    /**
     * AI 工具（agent-service）保存脚本草稿后或提交审批前：落 agent 版本快照并按当前内容执行静态检查
     * （写 script_check_report 与 custom_script.last_check_*，供审批中心展示与审批门禁）。
     */
    public Map<String, Object> snapshotAndCheck(String scriptId, String changeNote) {
        Map<String, Object> row = requireRow(scriptId);
        int version = asInt(row.get("version"), 1);
        saveVersionSnapshot(scriptId, version, str(row.get("name")), str(row.get("language")), str(row.get("content")),
                str(row.get("contentHash")), strOrNull(row.get("dependencyManifest")),
                strOrNull(row.get("networkWhitelist")), strOrNull(row.get("params")),
                asInt(row.get("timeoutMs"), DEFAULT_TIMEOUT_MS),
                StringUtils.hasText(changeNote) ? changeNote.trim() : "AI 生成脚本草稿",
                "agent", currentUserIdOrNull());
        return check(scriptId, null, "agent");
    }

    public Map<String, Object> latestCheckReport(String scriptId) {
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT r.report_id AS reportId, r.content_hash AS contentHash, r.status, "
                        + "r.error_count AS errorCount, r.warning_count AS warningCount, "
                        + "r.findings_json AS findingsJson, r.source, r.operator_id AS operatorId, "
                        + "u.real_name AS operatorName, r.create_time AS createTime "
                        + "FROM script_check_report r LEFT JOIN sys_user u ON u.user_id = r.operator_id "
                        + "WHERE r.script_id = ? ORDER BY r.create_time DESC LIMIT 1", scriptId);
        if (rows.isEmpty()) {
            return null;
        }
        return checkReportView(rows.get(0));
    }

    /** 审批中心展示：当前待审批内容对应的最近检查报告（哈希一致才算数）。 */
    public Map<String, Object> checkReportForContent(String scriptId, String contentHash) {
        if (!StringUtils.hasText(contentHash)) {
            return null;
        }
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT r.report_id AS reportId, r.content_hash AS contentHash, r.status, "
                        + "r.error_count AS errorCount, r.warning_count AS warningCount, "
                        + "r.findings_json AS findingsJson, r.source, r.operator_id AS operatorId, "
                        + "u.real_name AS operatorName, r.create_time AS createTime "
                        + "FROM script_check_report r LEFT JOIN sys_user u ON u.user_id = r.operator_id "
                        + "WHERE r.script_id = ? AND r.content_hash = ? ORDER BY r.create_time DESC LIMIT 1",
                scriptId, contentHash);
        if (rows.isEmpty()) {
            return null;
        }
        return checkReportView(rows.get(0));
    }

    private Map<String, Object> recordCheckReport(String scriptId, String contentHash, String source,
                                                  ScriptStaticChecker.CheckResult result, boolean updateSnapshot) {
        String reportId = Ids.id("SR");
        String findingsJson = toJson(findingsToMaps(result.findings()));
        bizJdbc.update("INSERT INTO script_check_report (report_id, script_id, content_hash, status, error_count, "
                        + "warning_count, findings_json, source, operator_id, create_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(3))",
                reportId, scriptId, contentHash, result.status(), result.errorCount(), result.warningCount(),
                findingsJson, source, currentUserIdOrNull());
        LocalDateTime now = LocalDateTime.now();
        if (updateSnapshot) {
            bizJdbc.update("UPDATE custom_script SET last_check_status = ?, last_check_hash = ?, last_check_time = NOW(3), "
                            + "last_check_summary = ? WHERE script_id = ?",
                    result.status(), contentHash, checkSummary(result), scriptId);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reportId", reportId);
        out.put("scriptId", scriptId);
        out.put("contentHash", contentHash);
        out.put("status", result.status());
        out.put("errorCount", result.errorCount());
        out.put("warningCount", result.warningCount());
        out.put("findings", findingsToMaps(result.findings()));
        out.put("source", source);
        out.put("createTime", now);
        return out;
    }

    // ------------------------------------------------------------------ 试运行

    public Map<String, Object> dryRun(String scriptId, ScriptDtos.DryRunRequest req) {
        Map<String, Object> row = requireRow(scriptId);
        String content = str(row.get("content"));
        String runtime = ScriptPolicy.runtimeOfLanguage(str(row.get("language")));
        List<String> deps = parseStrList(row.get("dependencyManifest"));
        List<String> network = parseStrList(row.get("networkWhitelist"));
        String hash = str(row.get("contentHash"));

        // 试运行前重新做静态检查并落快照（与沙箱同口径，任一 error 直接拒绝）
        ScriptStaticChecker.CheckResult checked = checker.check(runtime, content, deps, network);
        recordCheckReport(scriptId, hash, "workbench", checked, true);
        if (!checked.ok()) {
            throw BizException.badRequest("脚本未通过静态安全准入检查（" + checked.errorCount()
                    + " 项阻断问题）：" + firstErrorMessage(checked));
        }

        Map<String, Object> params = req != null && req.getParams() != null
                ? req.getParams() : parseJsonObject(row.get("params"));
        if (params == null) {
            params = new LinkedHashMap<>();
        }
        List<Map<String, Object>> inputRows = req != null && req.getInputRows() != null
                ? req.getInputRows() : List.of();
        validateInputRows(inputRows);
        int timeoutMs = asInt(row.get("timeoutMs"), DEFAULT_TIMEOUT_MS);
        String operatorId = currentUserIdOrNull();
        String runId = Ids.id("ST");
        // 凭据短期注入：签发任务级租约（凭证不可用直接 400，不落试运行记录），任务结束 finally 回收
        String credentialRef = resolveDryRunCredentialRef(req, params, parseJsonObject(row.get("params")));
        SandboxCredentialVault.Lease lease = credentialRef == null ? null
                : credentialVault.issue(credentialRef, "SCRIPT_TEST", runId, timeoutMs + CREDENTIAL_TTL_MARGIN_MS);
        try {
            bizJdbc.update("INSERT INTO script_test_run (run_id, script_id, content_hash, runtime, mode, params_json, "
                            + "input_rows_json, input_row_count, status, operator_id, create_time, update_time) "
                            + "VALUES (?, ?, ?, ?, 'dry_run', ?, ?, ?, 'QUEUED', ?, NOW(3), NOW(3))",
                    runId, scriptId, hash, runtime, toJson(params), truncate(toJson(inputRows), 200000),
                    inputRows.size(), operatorId);

            SandboxExecutionService.SubmitSpec spec = new SandboxExecutionService.SubmitSpec(
                    runtime, "dry_run", content, params, inputRows, deps, network, timeoutMs,
                    "SCRIPT_TEST", runId, scriptId, Ids.traceId(), DRY_RUN_LOAD_ROWS, timeoutMs + 15000L,
                    lease == null ? null : lease.payload());
            SandboxExecutionService.Outcome outcome;
            try {
                outcome = sandbox.submitAndWait(spec);
            } catch (SandboxClient.SandboxRejectedException e) {
                updateRunFailure(runId, null, "STATIC_REJECTED", truncate(e.getMessage(), 1024));
                auditService.record("script", "dry_run", scriptId, "runId=" + runId + " status=STATIC_REJECTED");
                Map<String, Object> out = runDetail(runId);
                out.put("findings", findingsToMaps(e.getFindings().stream()
                        .map(f -> new ScriptStaticChecker.Finding(f.severity(), f.code(), f.message(),
                                f.line() == null ? 0 : f.line(), f.col() == null ? 0 : f.col()))
                        .toList()));
                return out;
            } catch (BizException e) {
                String errorCode = e.getCode() == ErrorCode.UNAVAILABLE.getCode()
                        ? "SANDBOX_UNAVAILABLE" : "SUBMIT_FAILED";
                updateRunFailure(runId, null, errorCode, truncate(e.getMessage(), 1024));
                auditService.record("script", "dry_run", scriptId, "runId=" + runId + " status=FAILED error=" + e.getMessage());
                return runDetail(runId);
            }

            updateRunOutcome(runId, outcome);
            auditService.record("script", "dry_run", scriptId, "runId=" + runId + " taskId=" + outcome.taskId()
                    + " status=" + outcome.status() + " rows=" + outcome.rowCount()
                    + (lease == null ? "" : " credential=" + lease.credentialId()));
            Map<String, Object> out = runDetail(runId);
            out.put("rows", outcome.rows());
            return out;
        } finally {
            if (lease != null) {
                credentialVault.revoke(lease.leaseId(), "dry_run_end");
            }
        }
    }

    /**
     * 应用凭据绑定：
     * - 显式 credentialRef：空串=解除、非空=绑定（保存前校验可绑定性）；
     * - 未显式指定（null=保持）：params 自带 credential_ref 时按其校验；params 未携带时继承脚本原绑定，
     *   避免「只改参数/内容」的保存把绑定静默丢掉。
     * 仅保存凭证ID（不含明文）；绑定变更计入 materialChange（升版本 + 重新检查/审批）。
     */
    private Map<String, Object> applyCredentialRef(Map<String, Object> raw, String explicitRef,
                                                   Map<String, Object> existingParams) {
        Map<String, Object> params = raw == null ? new LinkedHashMap<>() : new LinkedHashMap<>(raw);
        if (explicitRef != null) {
            String ref = explicitRef.trim();
            if (ref.isEmpty()) {
                params.remove(CREDENTIAL_REF_KEY);
            } else {
                credentialVault.validateBindable(ref);
                params.put(CREDENTIAL_REF_KEY, ref);
            }
        } else if (!params.containsKey(CREDENTIAL_REF_KEY)) {
            String inherited = firstCredentialRef(existingParams);
            if (inherited != null) {
                params.put(CREDENTIAL_REF_KEY, inherited);
            }
        }
        Object existing = params.get(CREDENTIAL_REF_KEY);
        if (existing != null && StringUtils.hasText(String.valueOf(existing))) {
            String ref = String.valueOf(existing).trim();
            credentialVault.validateBindable(ref);
            params.put(CREDENTIAL_REF_KEY, ref);
        } else if (existing != null) {
            params.remove(CREDENTIAL_REF_KEY);
        }
        return params;
    }

    /**
     * 试运行凭据解析：显式 credentialRef 优先（空串=本次不注入）；
     * 未显式指定时取运行参数中的 credential_ref，仍无则回落到脚本自身绑定
     * （运行参数会整份替换脚本默认参数，不能因此丢失绑定）。
     */
    private String resolveDryRunCredentialRef(ScriptDtos.DryRunRequest req, Map<String, Object> params,
                                              Map<String, Object> scriptParams) {
        if (req != null && req.getCredentialRef() != null) {
            String ref = req.getCredentialRef().trim();
            return ref.isEmpty() ? null : ref;
        }
        String fromParams = firstCredentialRef(params);
        return fromParams != null ? fromParams : firstCredentialRef(scriptParams);
    }

    private String firstCredentialRef(Map<String, Object> params) {
        Object ref = params == null ? null : params.get(CREDENTIAL_REF_KEY);
        return ref != null && StringUtils.hasText(String.valueOf(ref)) ? String.valueOf(ref).trim() : null;
    }

    public List<Map<String, Object>> runs(String scriptId, int limit) {
        int safe = Math.max(1, Math.min(100, limit));
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                SELECT_RUN + "WHERE r.script_id = ? ORDER BY r.create_time DESC LIMIT " + safe, scriptId);
        return rows.stream().map(this::runView).toList();
    }

    public Map<String, Object> cancelRun(String scriptId, String runId) {
        Map<String, Object> run = runDetail(runId);
        if (!Objects.equals(scriptId, str(run.get("scriptId")))) {
            throw BizException.notFound("试运行记录不存在：" + runId);
        }
        String status = str(run.get("status"));
        if (!"QUEUED".equals(status) && !"RUNNING".equals(status)) {
            throw BizException.conflict("试运行已结束（" + status + "），无法取消");
        }
        String taskId = strOrNull(run.get("taskId"));
        if (StringUtils.hasText(taskId)) {
            try {
                sandbox.cancel(taskId);
            } catch (BizException e) {
                log.info("取消沙箱任务未生效（可能已结束）taskId={}: {}", taskId, e.getMessage());
            }
        }
        bizJdbc.update("UPDATE script_test_run SET status = 'CANCELLED', error_code = 'CANCELLED', "
                + "error_message = '已取消试运行', update_time = NOW(3) "
                + "WHERE run_id = ? AND status IN ('QUEUED', 'RUNNING')", runId);
        auditService.record("script", "dry_run.cancel", scriptId, "runId=" + runId + " taskId=" + taskId);
        return runDetail(runId);
    }

    public Map<String, Object> runDetail(String runId) {
        List<Map<String, Object>> rows = bizJdbc.queryForList(SELECT_RUN + "WHERE r.run_id = ? LIMIT 1", runId);
        if (rows.isEmpty()) {
            throw BizException.notFound("试运行记录不存在：" + runId);
        }
        return runView(rows.get(0));
    }

    private void updateRunFailure(String runId, String taskId, String errorCode, String errorMessage) {
        bizJdbc.update("UPDATE script_test_run SET task_id = COALESCE(?, task_id), status = 'FAILED', "
                + "error_code = ?, error_message = ?, update_time = NOW(3) WHERE run_id = ?",
                taskId, errorCode, errorMessage, runId);
    }

    private void updateRunOutcome(String runId, SandboxExecutionService.Outcome outcome) {
        boolean ok = outcome.succeeded();
        String artifactJson = outcome.artifact() == null ? null : toJson(outcome.artifact());
        bizJdbc.update("UPDATE script_test_run SET task_id = ?, status = ?, error_code = ?, error_message = ?, "
                        + "row_count = ?, duration_ms = ?, schema_json = ?, preview_json = ?, warnings_json = ?, "
                        + "artifact_json = ?, update_time = NOW(3) WHERE run_id = ?",
                outcome.taskId(), outcome.status(),
                ok ? null : truncate(outcome.errorCode(), 32),
                ok ? null : truncate(outcome.error(), 1024),
                ok ? outcome.rowCount() : null,
                outcome.durationMs(),
                outcome.schema() == null ? null : toJson(outcome.schema()),
                outcome.previewRows() == null || outcome.previewRows().isEmpty()
                        ? null : truncate(toJson(outcome.previewRows()), 200000),
                outcome.warnings() == null || outcome.warnings().isEmpty()
                        ? null : toJson(outcome.warnings()),
                artifactJson, runId);
    }

    // ------------------------------------------------------------------ 提交审批（门禁）

    public Map<String, Object> submitApproval(String scriptId, String opinion) {
        Map<String, Object> row = requireRow(scriptId);
        String status = str(row.get("status"));
        if ("待审批".equals(status)) {
            throw BizException.conflict("脚本已在待审批状态，请勿重复提交");
        }
        if (!"草稿".equals(status) && !"停用".equals(status)) {
            throw BizException.conflict("当前状态不允许提交审批：" + status + "（仅草稿或停用可提交）");
        }
        String content = str(row.get("content"));
        if (!StringUtils.hasText(content)) {
            throw BizException.badRequest("脚本内容为空，不能提交审批");
        }
        String runtime = ScriptPolicy.runtimeOfLanguage(str(row.get("language")));
        List<String> deps = parseStrList(row.get("dependencyManifest"));
        List<String> network = parseStrList(row.get("networkWhitelist"));
        String hash = str(row.get("contentHash"));

        // 门禁：提交前必须完成静态安全检查且无阻断问题（此处按当前内容重新检查并落快照，双保险）
        ScriptStaticChecker.CheckResult checked = checker.check(runtime, content, deps, network);
        recordCheckReport(scriptId, hash, "approval", checked, true);
        if (!checked.ok()) {
            auditService.record("script", "submit_approval.rejected", scriptId,
                    "静态检查未通过 errors=" + checked.errorCount());
            throw BizException.conflict("脚本未通过静态安全准入检查（" + checked.errorCount()
                    + " 项阻断问题），请修复后重新检查并提交：" + firstErrorMessage(checked));
        }
        int updated = bizJdbc.update("UPDATE custom_script SET status = '待审批', update_time = NOW(3) "
                + "WHERE script_id = ? AND status IN ('草稿', '停用')", scriptId);
        if (updated == 0) {
            throw BizException.conflict("脚本状态已变更，请刷新后重试");
        }
        int version = asInt(row.get("version"), 1);
        saveVersionSnapshot(scriptId, version, str(row.get("name")), str(row.get("language")), content, hash,
                strOrNull(row.get("dependencyManifest")), strOrNull(row.get("networkWhitelist")),
                strOrNull(row.get("params")), asInt(row.get("timeoutMs"), DEFAULT_TIMEOUT_MS),
                StringUtils.hasText(opinion) ? truncate("提交审批：" + opinion.trim(), 512) : "提交审批",
                "submit", currentUserIdOrNull());
        auditService.record("script", "submit_approval", scriptId,
                "version=" + version + (StringUtils.hasText(opinion) ? " opinion=" + opinion.trim() : ""));
        return detail(scriptId);
    }

    // ------------------------------------------------------------------ 审批通过 / 驳回（审批中心调用）

    public Map<String, Object> assertPending(String scriptId) {
        Map<String, Object> row = requireRow(scriptId);
        String status = str(row.get("status"));
        if (!"待审批".equals(status)) {
            throw BizException.conflict("脚本当前状态不是待审批：" + status);
        }
        return row;
    }

    /**
     * 审批通过：门禁（静态检查 PASS/WARN 且检查哈希与当前内容一致）→ 已生效 + approved_version/hash/time，
     * 并确保该版本存在 script_version 快照（source=approve，幂等）。AI_SCRIPT 执行只认「已生效且哈希匹配」。
     */
    public Map<String, Object> approve(String scriptId) {
        Map<String, Object> row = assertPending(scriptId);
        String content = str(row.get("content"));
        String hash = str(row.get("contentHash"));
        String checkStatus = str(row.get("lastCheckStatus"));
        String checkHash = strOrNull(row.get("lastCheckHash"));
        boolean checkFresh = StringUtils.hasText(checkHash) && checkHash.equals(hash);
        boolean checkPass = "PASS".equals(checkStatus) || "WARN".equals(checkStatus);
        if (!checkPass || !checkFresh || !hash.equals(sha256(content))) {
            auditService.record("script", "approve.rejected", scriptId,
                    "checkStatus=" + checkStatus + " checkFresh=" + checkFresh);
            throw BizException.conflict("脚本未通过静态安全检查或检查结果已过期（需检查通过且与当前内容一致），不能审批通过；"
                    + "请驳回并由提交人重新检查后提交");
        }
        int version = asInt(row.get("version"), 1);
        int updated = bizJdbc.update("UPDATE custom_script SET status = '已生效', approved_version = ?, approved_hash = ?, "
                        + "approved_time = NOW(3), update_time = NOW(3) WHERE script_id = ? AND status = '待审批'",
                version, hash, scriptId);
        if (updated == 0) {
            throw BizException.conflict("脚本状态已变更，请刷新后重试");
        }
        saveVersionSnapshot(scriptId, version, str(row.get("name")), str(row.get("language")), content, hash,
                strOrNull(row.get("dependencyManifest")), strOrNull(row.get("networkWhitelist")),
                strOrNull(row.get("params")), asInt(row.get("timeoutMs"), DEFAULT_TIMEOUT_MS),
                "审批通过生效", "approve", currentUserIdOrNull());
        auditService.record("script", "approve", scriptId, "version=" + version + " hash=" + shortHash(hash));
        return detail(scriptId);
    }

    /** 审批驳回：退回草稿（已存检查快照保留，修改内容后自动失效）。 */
    public Map<String, Object> reject(String scriptId) {
        assertPending(scriptId);
        int updated = bizJdbc.update("UPDATE custom_script SET status = '草稿', update_time = NOW(3) "
                + "WHERE script_id = ? AND status = '待审批'", scriptId);
        if (updated == 0) {
            throw BizException.conflict("脚本状态已变更，请刷新后重试");
        }
        auditService.record("script", "reject", scriptId, "审批驳回，退回草稿");
        return detail(scriptId);
    }

    // ------------------------------------------------------------------ 版本

    public List<Map<String, Object>> versions(String scriptId) {
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT v.version_id AS versionId, v.script_id AS scriptId, v.version, v.name, v.language, "
                        + "v.content_hash AS contentHash, v.dependency_manifest AS dependencyManifest, "
                        + "v.network_whitelist AS networkWhitelist, v.params, v.timeout_ms AS timeoutMs, "
                        + "v.change_note AS changeNote, v.source, v.operator_id AS operatorId, "
                        + "u.real_name AS operatorName, v.create_time AS createTime, "
                        + "CHAR_LENGTH(v.content) AS contentLength "
                        + "FROM script_version v LEFT JOIN sys_user u ON u.user_id = v.operator_id "
                        + "WHERE v.script_id = ? ORDER BY v.version DESC, v.create_time DESC LIMIT 100", scriptId);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>(r);
            item.put("dependencyManifest", parseStrList(item.get("dependencyManifest")));
            item.put("networkWhitelist", parseStrList(item.get("networkWhitelist")));
            item.put("params", parseJsonObject(item.get("params")));
            out.add(item);
        }
        return out;
    }

    public Map<String, Object> versionDetail(String scriptId, String versionId) {
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT v.version_id AS versionId, v.script_id AS scriptId, v.version, v.name, v.language, "
                        + "v.content, v.content_hash AS contentHash, v.dependency_manifest AS dependencyManifest, "
                        + "v.network_whitelist AS networkWhitelist, v.params, v.timeout_ms AS timeoutMs, "
                        + "v.change_note AS changeNote, v.source, v.operator_id AS operatorId, "
                        + "u.real_name AS operatorName, v.create_time AS createTime "
                        + "FROM script_version v LEFT JOIN sys_user u ON u.user_id = v.operator_id "
                        + "WHERE v.version_id = ? AND v.script_id = ? LIMIT 1", versionId, scriptId);
        if (rows.isEmpty()) {
            throw BizException.notFound("版本快照不存在：" + versionId);
        }
        Map<String, Object> item = new LinkedHashMap<>(rows.get(0));
        item.put("dependencyManifest", parseStrList(item.get("dependencyManifest")));
        item.put("networkWhitelist", parseStrList(item.get("networkWhitelist")));
        item.put("params", parseJsonObject(item.get("params")));
        item.put("runtime", ScriptPolicy.runtimeOfLanguage(str(item.get("language"))));
        return item;
    }

    public Map<String, Object> restoreVersion(String scriptId, String versionId, String changeNote) {
        Map<String, Object> script = requireRow(scriptId);
        String status = str(script.get("status"));
        if ("待审批".equals(status)) {
            throw BizException.conflict("脚本待审批中不可回滚版本，请先由审核人处理");
        }
        List<Map<String, Object>> vrows = bizJdbc.queryForList(
                "SELECT version_id AS versionId, version, name, language, content, content_hash AS contentHash, "
                        + "dependency_manifest AS dependencyManifest, network_whitelist AS networkWhitelist, "
                        + "params, timeout_ms AS timeoutMs FROM script_version "
                        + "WHERE version_id = ? AND script_id = ? LIMIT 1", versionId, scriptId);
        if (vrows.isEmpty()) {
            throw BizException.notFound("版本快照不存在：" + versionId);
        }
        Map<String, Object> v = vrows.get(0);
        String content = str(v.get("content"));
        validateContent(content);
        String language = normalizeLanguage(str(v.get("language")));
        String name = StringUtils.hasText(str(v.get("name"))) ? str(v.get("name")) : str(script.get("name"));
        String depsJson = strOrNull(v.get("dependencyManifest"));
        String networkJson = strOrNull(v.get("networkWhitelist"));
        String paramsJson = strOrNull(v.get("params"));
        int timeoutMs = normalizeTimeout(asInt(v.get("timeoutMs"), DEFAULT_TIMEOUT_MS));
        int oldVersion = asInt(v.get("version"), 1);
        int newVersion = asInt(script.get("version"), 1) + 1;
        String hash = sha256(content);
        bizJdbc.update("UPDATE custom_script SET name = ?, language = ?, content = ?, content_hash = ?, version = ?, "
                        + "dependency_manifest = ?, network_whitelist = ?, params = ?, timeout_ms = ?, status = '草稿', "
                        + "last_check_status = NULL, last_check_hash = NULL, last_check_time = NULL, "
                        + "last_check_summary = NULL, update_time = NOW(3) WHERE script_id = ?",
                name, language, content, hash, newVersion, depsJson, networkJson, paramsJson, timeoutMs, scriptId);
        String note = StringUtils.hasText(changeNote) ? truncate(changeNote.trim(), 512) : "回滚至版本 v" + oldVersion;
        saveVersionSnapshot(scriptId, newVersion, name, language, content, hash, depsJson, networkJson,
                paramsJson, timeoutMs, note, "rollback", currentUserIdOrNull());
        auditService.record("script", "restore_version", scriptId,
                "fromVersion=" + oldVersion + " newVersion=" + newVersion);
        return detail(scriptId);
    }

    private void saveVersionSnapshot(String scriptId, int version, String name, String language, String content,
                                     String contentHash, String depsJson, String networkJson, String paramsJson,
                                     int timeoutMs, String changeNote, String source, String operatorId) {
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT content_hash AS contentHash, source FROM script_version "
                        + "WHERE script_id = ? AND version = ? LIMIT 1", scriptId, version);
        if (!rows.isEmpty()) {
            // 同版本同内容：按生命周期阶段（save/agent < submit < approve）推进来源标记，不覆盖历史内容
            Map<String, Object> row = rows.get(0);
            String existingHash = row.get("contentHash") == null ? null : String.valueOf(row.get("contentHash"));
            String existingSource = row.get("source") == null ? "save" : String.valueOf(row.get("source"));
            if (contentHash != null && contentHash.equalsIgnoreCase(existingHash)
                    && stagePriority(source) >= stagePriority(existingSource)) {
                bizJdbc.update("UPDATE script_version SET source = ?, change_note = ?, "
                                + "operator_id = COALESCE(?, operator_id) WHERE script_id = ? AND version = ?",
                        source, truncate(changeNote, 512), operatorId, scriptId, version);
            }
            return;
        }
        bizJdbc.update("INSERT INTO script_version (version_id, script_id, version, name, language, content, "
                        + "content_hash, dependency_manifest, network_whitelist, params, timeout_ms, change_note, "
                        + "source, operator_id, create_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(3))",
                Ids.id("SV"), scriptId, version, name, language, content, contentHash, depsJson, networkJson,
                paramsJson, timeoutMs, truncate(changeNote, 512), source, operatorId);
    }

    /** 版本快照生命周期阶段优先级：同版本推进来源标记时只允许前进（保存 → 生成/提交 → 审批通过）。 */
    private static int stagePriority(String source) {
        if (source == null) {
            return 0;
        }
        switch (source) {
            case "approve":
                return 4;
            case "submit":
                return 3;
            case "agent":
            case "rollback":
                return 2;
            case "save":
            default:
                return 1;
        }
    }

    // ------------------------------------------------------------------ 内部辅助

    public Map<String, Object> requireRow(String scriptId) {
        if (!StringUtils.hasText(scriptId)) {
            throw BizException.badRequest("scriptId 不能为空");
        }
        List<Map<String, Object>> rows = bizJdbc.queryForList(SELECT_SCRIPT + "WHERE s.script_id = ? LIMIT 1",
                scriptId.trim());
        if (rows.isEmpty()) {
            throw BizException.notFound("脚本不存在：" + scriptId);
        }
        return rows.get(0);
    }

    private Map<String, Object> toView(Map<String, Object> row, boolean withContent) {
        Map<String, Object> out = new LinkedHashMap<>(row);
        if (!withContent) {
            out.remove("content");
        }
        out.put("dependencyManifest", parseStrList(out.get("dependencyManifest")));
        out.put("networkWhitelist", parseStrList(out.get("networkWhitelist")));
        Map<String, Object> viewParams = parseJsonObject(out.get("params"));
        out.put("params", viewParams);
        out.put("credentialRef", viewParams == null ? null : strOrNull(viewParams.get(CREDENTIAL_REF_KEY)));
        out.put("runtime", ScriptPolicy.runtimeOfLanguage(str(out.get("language"))));
        Object checkHash = out.remove("lastCheckHash");
        Object approvedHash = out.remove("approvedHash");
        boolean checkFresh = checkHash != null && String.valueOf(checkHash).equals(String.valueOf(out.get("contentHash")));
        out.put("checkFresh", checkFresh);
        boolean approvedMatches = "已生效".equals(str(out.get("status")))
                && approvedHash != null && String.valueOf(approvedHash).equals(String.valueOf(out.get("contentHash")));
        out.put("approvedMatches", approvedMatches);
        return out;
    }

    private Map<String, Object> runView(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>(raw);
        Object schema = out.remove("schemaJson");
        Object preview = out.remove("previewJson");
        Object warnings = out.remove("warningsJson");
        Object artifact = out.remove("artifactJson");
        out.put("schema", parseJsonList(schema));
        out.put("previewRows", parseJsonList(preview));
        out.put("warnings", parseJsonList(warnings));
        out.put("artifact", parseJsonObject(artifact));
        return out;
    }

    private Map<String, Object> checkReportView(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>(raw);
        Object findings = out.remove("findingsJson");
        out.put("findings", parseJsonList(findings));
        return out;
    }

    private Map<String, Object> checkView(ScriptStaticChecker.CheckResult result, String contentHash, boolean fresh) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", result.ok());
        out.put("status", result.status());
        out.put("errorCount", result.errorCount());
        out.put("warningCount", result.warningCount());
        out.put("contentHash", contentHash);
        out.put("matchesCurrent", fresh);
        out.put("findings", findingsToMaps(result.findings()));
        return out;
    }

    private List<Map<String, Object>> findingsToMaps(List<ScriptStaticChecker.Finding> findings) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ScriptStaticChecker.Finding f : findings) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("severity", f.severity());
            m.put("code", f.code());
            m.put("message", f.message());
            m.put("line", f.line());
            m.put("col", f.col());
            out.add(m);
        }
        return out;
    }

    private String checkSummary(ScriptStaticChecker.CheckResult result) {
        if (result.errorCount() > 0) {
            return truncate("存在 " + result.errorCount() + " 项阻断问题：" + firstErrorMessage(result), 512);
        }
        if (result.warningCount() > 0) {
            return "通过（" + result.warningCount() + " 项提示）";
        }
        return "通过（无问题）";
    }

    private String firstErrorMessage(ScriptStaticChecker.CheckResult result) {
        return result.findings().stream()
                .filter(f -> "error".equals(f.severity()))
                .findFirst()
                .map(f -> f.code() + " " + f.message() + "（第 " + f.line() + " 行）")
                .orElse("未知问题");
    }

    private void validateContent(String content) {
        if (content == null) {
            throw BizException.badRequest("脚本内容不能为空");
        }
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_SCRIPT_BYTES) {
            throw BizException.badRequest("脚本内容超过上限 " + MAX_SCRIPT_BYTES + " 字节");
        }
    }

    private void validateInputRows(List<Map<String, Object>> inputRows) {
        if (inputRows.size() > MAX_INPUT_ROWS) {
            throw BizException.badRequest("样例输入行不能超过 " + MAX_INPUT_ROWS + " 行");
        }
        for (int i = 0; i < inputRows.size(); i++) {
            if (inputRows.get(i) == null) {
                throw BizException.badRequest("样例输入第 " + (i + 1) + " 行为空");
            }
        }
        try {
            if (toJson(inputRows).getBytes(StandardCharsets.UTF_8).length > 512 * 1024) {
                throw BizException.badRequest("样例输入数据过大（上限 512KB）");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("样例输入无法序列化：" + e.getMessage());
        }
    }

    private String normalizeLanguage(String language) {
        String lang = language == null ? "" : language.trim().toLowerCase();
        if ("py".equals(lang) || "python3".equals(lang)) {
            lang = "python";
        }
        if ("js".equals(lang) || "node".equals(lang)) {
            lang = "javascript";
        }
        if (!LANGUAGES.contains(lang)) {
            throw BizException.badRequest("language 仅支持 python / javascript");
        }
        return lang;
    }

    private String normalizeSourceType(String sourceType) {
        if (!StringUtils.hasText(sourceType)) {
            return "manual";
        }
        String s = sourceType.trim().toLowerCase();
        if (!SOURCE_TYPES.contains(s)) {
            throw BizException.badRequest("sourceType 仅支持 manual / ai_generated / imported");
        }
        return s;
    }

    private String normalizeCheckSource(String source) {
        if (!StringUtils.hasText(source)) {
            return "workbench";
        }
        String s = source.trim().toLowerCase();
        return CHECK_SOURCES.contains(s) ? s : "workbench";
    }

    private int normalizeTimeout(Integer timeoutMs) {
        if (timeoutMs == null) {
            return DEFAULT_TIMEOUT_MS;
        }
        return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, timeoutMs));
    }

    private List<String> normalizeDependencies(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String v = item.trim();
            if (!out.contains(v)) {
                out.add(v);
            }
        }
        if (out.size() > MAX_LIST_ITEMS) {
            throw BizException.badRequest("依赖清单不能超过 " + MAX_LIST_ITEMS + " 项");
        }
        return out;
    }

    private List<String> normalizeHosts(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String host = item.trim().toLowerCase();
            if (!HOST_PATTERN.matcher(host).matches()) {
                throw BizException.badRequest("网络白名单主机格式不合法：" + item);
            }
            if (!out.contains(host)) {
                out.add(host);
            }
        }
        if (out.size() > MAX_LIST_ITEMS) {
            throw BizException.badRequest("网络白名单不能超过 " + MAX_LIST_ITEMS + " 项");
        }
        return out;
    }

    private String currentUserIdOrNull() {
        UserPrincipal p = SecurityUtils.currentOrNull();
        return p == null ? null : p.getUserId();
    }

    private static String shortHash(String hash) {
        return hash == null ? "" : hash.substring(0, Math.min(12, hash.length()));
    }

    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 计算失败", e);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw BizException.badRequest("JSON 序列化失败：" + e.getMessage());
        }
    }

    private boolean canonicalEquals(String leftJson, String rightJson) {
        try {
            Object left = StringUtils.hasText(leftJson) ? objectMapper.readTree(leftJson) : null;
            Object right = StringUtils.hasText(rightJson) ? objectMapper.readTree(rightJson) : null;
            if (left == null && right == null) {
                return true;
            }
            if (left == null || right == null) {
                return false;
            }
            return left.equals(right);
        } catch (Exception e) {
            return Objects.equals(leftJson, rightJson);
        }
    }

    private List<String> parseStrList(Object raw) {
        if (raw == null) {
            return new ArrayList<>();
        }
        if (raw instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object item : list) {
                if (item != null && StringUtils.hasText(String.valueOf(item))) {
                    out.add(String.valueOf(item).trim());
                }
            }
            return out;
        }
        String text = String.valueOf(raw).trim();
        if (!text.startsWith("[")) {
            return new ArrayList<>();
        }
        try {
            List<String> out = objectMapper.readValue(text, new TypeReference<List<String>>() {
            });
            return out == null ? new ArrayList<>() : out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private List<Object> parseJsonList(Object raw) {
        if (raw == null) {
            return new ArrayList<>();
        }
        if (raw instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        String text = String.valueOf(raw).trim();
        if (!text.startsWith("[")) {
            return new ArrayList<>();
        }
        try {
            List<Object> out = objectMapper.readValue(text, new TypeReference<List<Object>>() {
            });
            return out == null ? new ArrayList<>() : out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private Map<String, Object> parseJsonObject(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Map<?, ?> m) {
            Map<String, Object> typed = new LinkedHashMap<>();
            m.forEach((k, v) -> typed.put(String.valueOf(k), v));
            return typed;
        }
        String text = String.valueOf(raw).trim();
        if (!text.startsWith("{")) {
            return null;
        }
        try {
            Map<String, Object> out = objectMapper.readValue(text,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer asInt(Object raw, int fallback) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        try {
            return raw == null ? fallback : Integer.valueOf(String.valueOf(raw));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String str(Object raw) {
        return raw == null ? "" : String.valueOf(raw);
    }

    private static String strOrNull(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }
}
