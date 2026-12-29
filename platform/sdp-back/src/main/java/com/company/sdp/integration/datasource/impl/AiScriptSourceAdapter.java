package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.module.m2credential.application.SandboxCredentialVault;
import com.company.sdp.module.m4script.application.SandboxExecutionService;
import com.company.sdp.module.m4script.application.ScriptService;
import com.company.sdp.module.m4script.domain.ScriptPolicy;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自动化脚本（AI）数据源适配器（M4.1）：经独立沙箱服务真实执行已审批生效的脚本。
 * 红线：仅执行「已生效 且 approved_hash=内容哈希 且 静态检查哈希与内容一致」的脚本；
 * 脚本不携带明文凭据，运行参数由平台注入（params + 水位 + 任务上下文），执行经 sandbox-service 隔离运行。
 * 脚本选择：sourceConfig.scriptId 显式指定；否则按需求（__sdp_demandId）最近一次已生效脚本自动匹配。
 */
@Component
public class AiScriptSourceAdapter implements SourceAdapter {

    public static final String TYPE = "AI_SCRIPT";

    /** 凭据绑定键（与脚本工作台一致：仅保存凭证ID，不含明文）。 */
    private static final String CREDENTIAL_REF_KEY = "credential_ref";
    /** 凭据租约有效期 = 任务超时 + 余量（平台与沙箱两侧均夹紧上限）。 */
    private static final long CREDENTIAL_TTL_MARGIN_MS = 30000L;

    private static final String SELECT_SCRIPT = "SELECT script_id AS scriptId, demand_id AS demandId, name, language, "
            + "content, content_hash AS contentHash, status, approved_hash AS approvedHash, "
            + "approved_version AS approvedVersion, last_check_status AS lastCheckStatus, "
            + "last_check_hash AS lastCheckHash, dependency_manifest AS dependencyManifest, "
            + "network_whitelist AS networkWhitelist, params, timeout_ms AS timeoutMs, version "
            + "FROM custom_script ";

    private final ObjectMapper objectMapper;
    private final JdbcTemplate bizJdbc;
    private final SandboxExecutionService sandbox;
    private final SandboxCredentialVault credentialVault;

    public AiScriptSourceAdapter(ObjectMapper objectMapper,
                                 @Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc,
                                 SandboxExecutionService sandbox,
                                 SandboxCredentialVault credentialVault) {
        this.objectMapper = objectMapper;
        this.bizJdbc = bizJdbc;
        this.sandbox = sandbox;
        this.credentialVault = credentialVault;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> script = resolveApprovedScript(config);
            Map<String, Object> health = sandbox.health();
            if (!Boolean.TRUE.equals(health.get("available"))) {
                Object message = health.get("message");
                return new ProbeResult(false, System.currentTimeMillis() - start,
                        "沙箱服务不可用：" + (message == null ? "请检查 sandbox-service" : message));
            }
            return new ProbeResult(true, System.currentTimeMillis() - start,
                    "脚本《" + script.get("name") + "》v" + script.get("version") + " 已生效，沙箱可用");
        } catch (Exception e) {
            return new ProbeResult(false, System.currentTimeMillis() - start, e.getMessage());
        }
    }

    @Override
    public List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows) {
        Map<String, Object> script = resolveApprovedScript(config);
        String scriptId = str(script.get("scriptId"));
        String runtime = ScriptPolicy.runtimeOfLanguage(str(script.get("language")));
        String content = str(script.get("content"));
        int timeoutMs = intOf(script.get("timeoutMs"), 30000);
        int limitRows = Math.max(1, maxRows);
        Map<String, Object> params = buildParams(script, config, limitRows);
        String batchNo = trimToNull(strOrNull(config.get("__sdp_batchNo")));
        String traceId = trimToNull(strOrNull(config.get("__sdp_traceId")));

        // 凭据短期注入：按脚本绑定的 credential_ref 签发任务级租约，任务结束 finally 回收
        String credentialRef = resolveCredentialRef(script);
        SandboxCredentialVault.Lease lease = null;
        if (credentialRef != null) {
            try {
                lease = credentialVault.issue(credentialRef, "SCRIPT_EXEC",
                        batchNo == null ? scriptId : batchNo, timeoutMs + CREDENTIAL_TTL_MARGIN_MS);
            } catch (Exception e) {
                throw new IllegalStateException("脚本绑定凭证不可用：" + e.getMessage(), e);
            }
        }

        SandboxExecutionService.SubmitSpec spec = new SandboxExecutionService.SubmitSpec(
                runtime, "execute", content, params, List.of(),
                parseStrList(script.get("dependencyManifest")), parseStrList(script.get("networkWhitelist")),
                timeoutMs, "SCRIPT_EXEC", batchNo == null ? "manual" : batchNo, scriptId, traceId,
                limitRows, timeoutMs + 20000L, lease == null ? null : lease.payload());
        SandboxExecutionService.Outcome outcome;
        try {
            outcome = sandbox.submitAndWait(spec);
        } catch (Exception e) {
            // 沙箱不可用/提交被拒/超时：抛出由 JobRunService 统一重试与告警
            throw new IllegalStateException("脚本沙箱提交失败：" + e.getMessage(), e);
        } finally {
            if (lease != null) {
                credentialVault.revoke(lease.leaseId(), "script_exec_end");
            }
        }
        if (!outcome.succeeded()) {
            String code = StringUtils.hasText(outcome.errorCode()) ? outcome.errorCode() : "EXEC_FAILED";
            String error = StringUtils.hasText(outcome.error()) ? outcome.error() : outcome.status();
            throw new IllegalStateException("脚本执行失败（" + code + "）：" + error);
        }
        List<Map<String, Object>> rawRows = outcome.rows() == null ? List.of() : outcome.rows();
        List<Map<String, Object>> rows = rawRows;
        if (rows.size() > limitRows) {
            rows = rows.subList(0, limitRows);
        }
        // 结果受控入库元信息：沙箱产物引用（sha256/bytes/TTL）、结构、水位提示写回配置，
        // 由 CollectExecutor 读为 ArtifactMeta 进入幂等台账，禁止旁路直写结果表
        Map<String, Object> resultMeta = new LinkedHashMap<>();
        resultMeta.put("taskId", outcome.taskId());
        resultMeta.put("rowCount", rawRows.size());
        resultMeta.put("truncated", rawRows.size() > rows.size());
        if (outcome.artifact() != null && StringUtils.hasText(strOrNull(outcome.artifact().get("sha256")))) {
            resultMeta.put("sha256", String.valueOf(outcome.artifact().get("sha256")).trim());
            resultMeta.put("bytes", outcome.artifact().get("bytes"));
            resultMeta.put("expiresAt", outcome.artifact().get("expiresAt"));
        }
        resultMeta.put("schema", outcome.schema());
        resultMeta.put("watermarkHint", outcome.watermarkHint());
        resultMeta.put("warnings", outcome.warnings() == null ? List.of() : outcome.warnings());
        config.put(SourceAdapter.RESULT_META, resultMeta);
        return rows;
    }

    /** 解析可执行脚本并做执行前红线校验（已生效 + 审批哈希一致 + 检查快照新鲜）。 */
    private Map<String, Object> resolveApprovedScript(Map<String, Object> config) {
        String scriptId = trimToNull(firstStr(config, "scriptId", "script_id"));
        String demandId = trimToNull(firstStr(config, "__sdp_demandId", "demandId", "demand_id"));
        Map<String, Object> script;
        if (scriptId != null) {
            List<Map<String, Object>> rows = bizJdbc.queryForList(SELECT_SCRIPT + "WHERE script_id = ? LIMIT 1",
                    scriptId);
            if (rows.isEmpty()) {
                throw new IllegalStateException("脚本不存在：" + scriptId);
            }
            script = rows.get(0);
        } else if (demandId != null) {
            List<Map<String, Object>> rows = bizJdbc.queryForList(SELECT_SCRIPT
                    + "WHERE demand_id = ? AND status = '已生效' "
                    + "ORDER BY approved_time DESC, update_time DESC LIMIT 1", demandId);
            if (rows.isEmpty()) {
                throw new IllegalStateException("需求 " + demandId
                        + " 尚无已生效脚本；请在脚本工作台完成静态检查、试运行与审批生效后再执行");
            }
            script = rows.get(0);
        } else {
            throw new IllegalStateException("AI_SCRIPT 数据源未指定 scriptId，且当前不是需求执行上下文（缺少需求标识）");
        }
        String name = str(script.get("name"));
        String status = str(script.get("status"));
        if (!"已生效".equals(status)) {
            throw new IllegalStateException("脚本《" + name + "》当前状态为「" + status + "」，仅已生效脚本可执行");
        }
        String content = str(script.get("content"));
        String contentHash = str(script.get("contentHash"));
        String approvedHash = strOrNull(script.get("approvedHash"));
        String actualHash = ScriptService.sha256(content);
        if (!StringUtils.hasText(approvedHash) || !approvedHash.equalsIgnoreCase(contentHash)
                || !actualHash.equalsIgnoreCase(approvedHash)) {
            throw new IllegalStateException("脚本《" + name + "》内容与审批生效版本不一致，禁止执行；请重新提交审批");
        }
        String checkStatus = strOrNull(script.get("lastCheckStatus"));
        String checkHash = strOrNull(script.get("lastCheckHash"));
        if (!("PASS".equals(checkStatus) || "WARN".equals(checkStatus))
                || !StringUtils.hasText(checkHash) || !checkHash.equalsIgnoreCase(contentHash)) {
            throw new IllegalStateException("脚本《" + name + "》缺少与当前内容一致的静态安全检查记录，禁止执行；请重新检查并提交审批");
        }
        return script;
    }

    /** 读取脚本绑定的凭证ID（仅取脚本自身 params，不接受任务配置覆盖）。 */
    private String resolveCredentialRef(Map<String, Object> script) {
        Object raw = script.get("params");
        Map<String, Object> params = null;
        if (raw instanceof String text && text.trim().startsWith("{")) {
            try {
                params = objectMapper.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() {
                });
            } catch (Exception ignored) {
                // 历史脏数据按未绑定处理
            }
        } else if (raw instanceof Map<?, ?> map) {
            Map<String, Object> copied = new LinkedHashMap<>();
            map.forEach((k, v) -> copied.put(String.valueOf(k), v));
            params = copied;
        }
        if (params == null) {
            return null;
        }
        Object ref = params.get(CREDENTIAL_REF_KEY);
        return ref != null && StringUtils.hasText(String.valueOf(ref)) ? String.valueOf(ref).trim() : null;
    }

    /** 运行参数 = 脚本默认 params ← 需求配置 params ← 水位线/上下文（平台注入，防伪造）。 */
    private Map<String, Object> buildParams(Map<String, Object> script, Map<String, Object> config, int maxRows) {
        Map<String, Object> params = new LinkedHashMap<>();
        Object raw = script.get("params");
        if (raw instanceof String text && text.trim().startsWith("{")) {
            try {
                params.putAll(objectMapper.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() {
                }));
            } catch (Exception ignored) {
                // 历史脏数据按空参数处理
            }
        } else if (raw instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    params.put(String.valueOf(k), v);
                }
            });
        }
        Object cfgParams = config.get("params");
        if (cfgParams instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    params.put(String.valueOf(k), v);
                }
            });
        } else if (cfgParams instanceof String text && text.trim().startsWith("{")) {
            try {
                params.putAll(objectMapper.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() {
                }));
            } catch (Exception ignored) {
                // 非法参数忽略，不影响平台注入上下文
            }
        }
        Object watermarks = config.get("watermarks");
        if (watermarks instanceof Map<?, ?> wm && !wm.isEmpty()) {
            Map<String, Object> typed = new LinkedHashMap<>();
            wm.forEach((k, v) -> {
                if (k != null && v != null) {
                    typed.put(String.valueOf(k), String.valueOf(v));
                }
            });
            if (!typed.isEmpty()) {
                params.put("watermarks", typed);
                if (typed.size() == 1) {
                    params.put("watermarkValue", typed.values().iterator().next());
                }
            }
        }
        Object wmValue = config.get("watermarkValue");
        if (wmValue != null && StringUtils.hasText(String.valueOf(wmValue))) {
            params.put("watermarkValue", String.valueOf(wmValue));
        }
        params.put("maxRows", maxRows);
        putIfText(params, "demandId", config.get("__sdp_demandId"));
        putIfText(params, "jobId", config.get("__sdp_jobId"));
        putIfText(params, "batchNo", config.get("__sdp_batchNo"));
        putIfText(params, "traceId", config.get("__sdp_traceId"));
        return params;
    }

    private static void putIfText(Map<String, Object> target, String key, Object value) {
        if (value != null && StringUtils.hasText(String.valueOf(value))) {
            target.put(key, String.valueOf(value));
        }
    }

    private static String firstStr(Map<String, Object> config, String... keys) {
        if (config == null) {
            return null;
        }
        for (String key : keys) {
            Object v = config.get(key);
            if (v != null && StringUtils.hasText(String.valueOf(v))) {
                return String.valueOf(v);
            }
        }
        return null;
    }

    private List<String> parseStrList(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw instanceof List<?> list) {
            return list.stream().filter(v -> v != null && StringUtils.hasText(String.valueOf(v)))
                    .map(String::valueOf).toList();
        }
        String text = String.valueOf(raw).trim();
        if (!text.startsWith("[")) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(text, new TypeReference<List<String>>() {
            });
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            return List.of();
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
        return t.isEmpty() || "null".equals(t) ? null : t;
    }

    private static int intOf(Object raw, int fallback) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        try {
            return raw == null ? fallback : Integer.parseInt(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
