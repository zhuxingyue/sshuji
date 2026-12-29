package com.company.sdp.module.m2credential.application;

import com.company.sdp.common.BizException;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2credential.entity.CredentialEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迭代四 M4.1 sandbox-credential-vault：沙箱任务级短期凭据签发与回收。
 *
 * 红线：
 * - 沙箱不接触原始密文，也不落明文：平台按 credentialId 内存解密后仅下发 authType 声明字段；
 * - 租约仅存活于内存（leaseId + 短 TTL），任务结束/失败/超时由调用方 finally 回收；
 * - 明文不得出现在接口响应、日志、审计 detail 与沙箱任务台账中（审计只记 leaseId/scope/authType/TTL）。
 */
@Slf4j
@Service
public class SandboxCredentialVault {

    /** 可注入脚本沙箱的认证类型（NONE 无字段、OAUTH2 为预留不参与运行时注入）。 */
    public static final List<String> SCRIPT_ALLOWED_AUTH_TYPES = List.of(
            "DB_PASSWORD", "BASIC", "BEARER", "API_KEY", "AK_SK", "SERVICE_TOKEN", "CUSTOM_HEADERS");

    /** 任务级凭据租约：fields 含明文，禁止日志/落库/回传（toString 已掩码）。 */
    public record Lease(String leaseId, String credentialId, String authType, Map<String, Object> fields,
                        List<String> secretKeys, String scope, String bizId, Instant issuedAt, Instant expiresAt) {

        /** 下发沙箱的 credential 载荷（仅经 HTTP 任务请求传输）。 */
        public Map<String, Object> payload() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("leaseId", leaseId);
            out.put("credentialId", credentialId);
            out.put("authType", authType);
            out.put("fields", fields);
            out.put("secretKeys", secretKeys);
            out.put("scope", scope);
            out.put("expiresAt", expiresAt.toString());
            return out;
        }

        @Override
        public String toString() {
            return "Lease{leaseId=" + leaseId + ", credentialId=" + credentialId + ", authType=" + authType
                    + ", scope=" + scope + ", bizId=" + bizId + ", expiresAt=" + expiresAt
                    + ", fields=" + AuthTypeSchema.MASK + "}";
        }
    }

    private final CredentialService credentialService;
    private final AuditService auditService;
    private final long maxTtlMs;
    private final long minTtlMs;
    private final Map<String, Lease> leases = new ConcurrentHashMap<>();

    public SandboxCredentialVault(CredentialService credentialService, AuditService auditService,
                                  @Value("${sdp.sandbox.credential.max-ttl-ms:300000}") long maxTtlMs,
                                  @Value("${sdp.sandbox.credential.min-ttl-ms:5000}") long minTtlMs) {
        this.credentialService = credentialService;
        this.auditService = auditService;
        this.maxTtlMs = maxTtlMs > 0 ? maxTtlMs : 300000L;
        this.minTtlMs = minTtlMs > 0 ? Math.min(minTtlMs, this.maxTtlMs) : 5000L;
    }

    /**
     * 签发任务级短期凭据租约（仅内存）。
     * 校验：凭证存在 / 启用 / 未过期 / authType 在脚本沙箱白名单内。
     */
    public Lease issue(String credentialId, String scope, String bizId, long ttlMs) {
        String id = trimToNull(credentialId);
        if (id == null) {
            throw BizException.badRequest("未指定凭证");
        }
        Map<String, Object> expanded;
        try {
            expanded = credentialService.expandForRuntime(id, SCRIPT_ALLOWED_AUTH_TYPES);
        } catch (BizException e) {
            throw e;
        } catch (IllegalStateException e) {
            throw BizException.badRequest(e.getMessage());
        }
        CredentialEntity entity = credentialService.require(id);
        String authType = entity.getAuthType();
        Map<String, Object> fields = new LinkedHashMap<>();
        for (AuthTypeSchema.FieldDef f : AuthTypeSchema.fields(authType)) {
            Object v = expanded.get(f.key());
            if (v != null) {
                fields.put(f.key(), v);
            }
        }
        if (fields.isEmpty()) {
            throw BizException.badRequest("凭证无可用字段，无法注入沙箱：" + entity.getCredentialName());
        }
        long ttl = clampTtl(ttlMs);
        Instant now = Instant.now();
        String leaseId = "clease_" + UUID.randomUUID().toString().replace("-", "");
        Lease lease = new Lease(leaseId, id, authType, fields, AuthTypeSchema.secretKeys(authType),
                StringUtils.hasText(scope) ? scope : "SCRIPT", bizId, now, now.plusMillis(ttl));
        purgeExpired(now);
        leases.put(leaseId, lease);
        credentialService.markUsed(id);
        auditService.record("credential", "sandbox_issue", id,
                "leaseId=" + leaseId + " scope=" + lease.scope() + " bizId=" + bizId
                        + " authType=" + authType + " ttlMs=" + ttl);
        return lease;
    }

    /** 回收租约（任务结束/失败/超时即时调用；幂等）。 */
    public void revoke(String leaseId, String reason) {
        if (!StringUtils.hasText(leaseId)) {
            return;
        }
        Lease removed = leases.remove(leaseId);
        if (removed == null) {
            return;
        }
        auditService.record("credential", "sandbox_revoke", removed.credentialId(),
                "leaseId=" + leaseId + " scope=" + removed.scope() + " bizId=" + removed.bizId()
                        + " reason=" + (StringUtils.hasText(reason) ? reason : "task_end"));
    }

    /** 清理已过期租约（签发时顺带执行，避免长期驻留内存）。 */
    public int purgeExpired() {
        return purgeExpired(Instant.now());
    }

    /** 绑定前校验（保存脚本时调用）：不通过抛 400。 */
    public Map<String, Object> validateBindable(String credentialId) {
        String id = trimToNull(credentialId);
        if (id == null) {
            throw BizException.badRequest("凭证ID不能为空");
        }
        CredentialEntity entity = credentialService.require(id);
        assertBindable(entity);
        return credentialService.summary(id);
    }

    /** 凭证摘要（不含明文）；不存在/已删除时返回 null，供详情展示。 */
    public Map<String, Object> trySummary(String credentialId) {
        String id = trimToNull(credentialId);
        if (id == null) {
            return null;
        }
        try {
            return credentialService.summary(id);
        } catch (Exception e) {
            return null;
        }
    }

    /** 脚本工作台「绑定凭证」选择器：启用、未过期且 authType 支持沙箱注入的凭证摘要。 */
    public List<Map<String, Object>> bindableSummaries(int limit) {
        return credentialService.bindableSummaries(SCRIPT_ALLOWED_AUTH_TYPES, limit);
    }

    /** 运行时能力元信息（供 /scripts/runtime 与前端契约文案展示）。 */
    public Map<String, Object> meta() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", true);
        out.put("injection", "readonly-file");
        out.put("mask", AuthTypeSchema.MASK);
        out.put("minTtlMs", minTtlMs);
        out.put("maxTtlMs", maxTtlMs);
        out.put("allowedAuthTypes", SCRIPT_ALLOWED_AUTH_TYPES);
        out.put("activeLeases", leases.size());
        return out;
    }

    public boolean isAllowedAuthType(String authType) {
        return authType != null && SCRIPT_ALLOWED_AUTH_TYPES.contains(authType);
    }

    private void assertBindable(CredentialEntity entity) {
        if (!"启用".equals(entity.getStatus())) {
            throw BizException.badRequest("凭证已停用，无法绑定脚本：" + entity.getCredentialName());
        }
        if (entity.getExpireTime() != null && entity.getExpireTime().isBefore(LocalDateTime.now())) {
            throw BizException.badRequest("凭证已过期，无法绑定脚本：" + entity.getCredentialName());
        }
        if (!isAllowedAuthType(entity.getAuthType())) {
            throw BizException.badRequest("凭证认证类型 " + entity.getAuthType()
                    + " 不支持注入脚本沙箱，可选：" + String.join("/", SCRIPT_ALLOWED_AUTH_TYPES));
        }
    }

    private int purgeExpired(Instant now) {
        int removed = 0;
        for (Map.Entry<String, Lease> entry : new ArrayList<>(leases.entrySet())) {
            if (entry.getValue().expiresAt().isBefore(now) && leases.remove(entry.getKey(), entry.getValue())) {
                removed += 1;
            }
        }
        return removed;
    }

    private long clampTtl(long ttlMs) {
        long ttl = ttlMs > 0 ? ttlMs : maxTtlMs;
        return Math.max(minTtlMs, Math.min(ttl, maxTtlMs));
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
