package com.company.sdp.module.openapi.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.company.sdp.module.openapi.entity.ApiCredential;
import com.company.sdp.module.openapi.mapper.ApiCredentialMapper;
import com.company.sdp.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

/**
 * 迭代二（FR-06）开放 API 凭据管理：创建（密钥一次性明文返回）、重置、启停、配额与有效期维护。
 * 列表与日志永不返回密钥明文或密文。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OpenApiCredentialService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ApiCredentialMapper credentialMapper;
    private final CredentialCipher credentialCipher;
    private final AuditService auditService;

    public List<ApiCredential> list() {
        List<ApiCredential> list = credentialMapper.selectList(new LambdaQueryWrapper<ApiCredential>()
                .orderByDesc(ApiCredential::getCreateTime));
        list.forEach(this::desensitize);
        return list;
    }

    public ApiCredential create(ApiCredential input) {
        if (input == null || !StringUtils.hasText(input.getAppName())) {
            throw BizException.badRequest("凭据名称不能为空");
        }
        String appKey = "ak_" + randomHex(12);
        String plainSecret = "sk_" + randomHex(24);
        ApiCredential entity = new ApiCredential();
        entity.setAppKey(appKey);
        entity.setAppName(input.getAppName().trim());
        entity.setAppSecret(credentialCipher.encrypt(plainSecret));
        entity.setOwnerId(StringUtils.hasText(input.getOwnerId()) ? input.getOwnerId() : SecurityUtils.userId());
        entity.setLimitQps(normalizeQps(input.getLimitQps()));
        entity.setQuota(normalizeQuota(input.getQuota()));
        entity.setQuotaUsed(0L);
        entity.setStatus("启用");
        entity.setExpireTime(input.getExpireTime());
        entity.setCreateTime(LocalDateTime.now());
        credentialMapper.insert(entity);
        auditService.record("openapi", "credential_create", appKey,
                "创建开放 API 凭据：" + entity.getAppName() + "，QPS " + entity.getLimitQps()
                        + "，配额 " + entity.getQuota());
        ApiCredential vo = desensitize(entity);
        vo.setAppSecretPlain(plainSecret);
        return vo;
    }

    public ApiCredential update(String appKey, ApiCredential patch) {
        ApiCredential existing = require(appKey);
        String appName = patch.getAppName() != null ? patch.getAppName().trim() : existing.getAppName();
        if (!StringUtils.hasText(appName)) {
            throw BizException.badRequest("凭据名称不能为空");
        }
        Integer limitQps = patch.getLimitQps() != null ? normalizeQps(patch.getLimitQps()) : existing.getLimitQps();
        Long quota = patch.getQuota() != null ? normalizeQuota(patch.getQuota()) : existing.getQuota();
        String status = StringUtils.hasText(patch.getStatus()) ? patch.getStatus() : existing.getStatus();
        if (!"启用".equals(status) && !"停用".equals(status)) {
            throw BizException.badRequest("状态非法，可选值：启用/停用");
        }
        LocalDateTime expireTime = patch.getExpireTime() != null ? patch.getExpireTime() : existing.getExpireTime();
        credentialMapper.update(null, new LambdaUpdateWrapper<ApiCredential>()
                .eq(ApiCredential::getAppKey, appKey)
                .set(ApiCredential::getAppName, appName)
                .set(ApiCredential::getLimitQps, limitQps)
                .set(ApiCredential::getQuota, quota)
                .set(ApiCredential::getStatus, status)
                .set(ApiCredential::getExpireTime, expireTime));
        existing.setAppName(appName);
        existing.setLimitQps(limitQps);
        existing.setQuota(quota);
        existing.setStatus(status);
        existing.setExpireTime(expireTime);
        auditService.record("openapi", "credential_update", appKey,
                "更新开放 API 凭据：" + appName + "，状态 " + status + "，QPS " + limitQps + "，配额 " + quota);
        return desensitize(existing);
    }

    public ApiCredential toggle(String appKey, boolean enabled) {
        ApiCredential existing = require(appKey);
        String status = enabled ? "启用" : "停用";
        credentialMapper.update(null, new LambdaUpdateWrapper<ApiCredential>()
                .eq(ApiCredential::getAppKey, appKey)
                .set(ApiCredential::getStatus, status));
        existing.setStatus(status);
        auditService.record("openapi", "credential_toggle", appKey, (enabled ? "启用" : "停用") + "开放 API 凭据");
        return desensitize(existing);
    }

    public ApiCredential resetSecret(String appKey) {
        ApiCredential existing = require(appKey);
        String plainSecret = "sk_" + randomHex(24);
        credentialMapper.update(null, new LambdaUpdateWrapper<ApiCredential>()
                .eq(ApiCredential::getAppKey, appKey)
                .set(ApiCredential::getAppSecret, credentialCipher.encrypt(plainSecret)));
        existing.setAppSecret(credentialCipher.encrypt(plainSecret));
        auditService.record("openapi", "credential_reset_secret", appKey, "重置开放 API 密钥：" + existing.getAppName());
        ApiCredential vo = desensitize(existing);
        vo.setAppSecretPlain(plainSecret);
        return vo;
    }

    public void delete(String appKey) {
        ApiCredential existing = require(appKey);
        credentialMapper.deleteById(appKey);
        auditService.record("openapi", "credential_delete", appKey, "删除开放 API 凭据：" + existing.getAppName());
    }

    public ApiCredential require(String appKey) {
        ApiCredential entity = credentialMapper.selectById(appKey);
        if (entity == null) {
            throw BizException.notFound("开放 API 凭据不存在：" + appKey);
        }
        return entity;
    }

    /** 供验签使用：解密后的明文密钥，严禁写入日志/审计/响应。 */
    public String decryptSecret(ApiCredential credential) {
        return credentialCipher.decrypt(credential.getAppSecret());
    }

    public void incrementQuotaUsed(String appKey) {
        credentialMapper.update(null, new LambdaUpdateWrapper<ApiCredential>()
                .eq(ApiCredential::getAppKey, appKey)
                .setSql("quota_used = quota_used + 1"));
    }

    private ApiCredential desensitize(ApiCredential entity) {
        entity.setAppSecret(null);
        entity.setAppSecretPlain(null);
        return entity;
    }

    private Integer normalizeQps(Integer qps) {
        if (qps == null) {
            return 10;
        }
        if (qps < 1 || qps > 10000) {
            throw BizException.badRequest("QPS 限制需在 1~10000 之间");
        }
        return qps;
    }

    private Long normalizeQuota(Long quota) {
        if (quota == null) {
            return 0L;
        }
        if (quota < 0) {
            throw BizException.badRequest("配额不能为负数（0 表示不限）");
        }
        return quota;
    }

    private String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }
}
