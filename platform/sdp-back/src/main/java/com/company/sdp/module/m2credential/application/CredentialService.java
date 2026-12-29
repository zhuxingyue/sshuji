package com.company.sdp.module.m2credential.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2credential.dto.CredentialDTO;
import com.company.sdp.module.m2credential.dto.CredentialView;
import com.company.sdp.module.m2credential.entity.CredentialEntity;
import com.company.sdp.module.m2credential.mapper.CredentialMapper;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 凭证中心（credential-vault）：独立出站凭证的加密存储 / 掩码回显 / 复用 / 轮换 / 引用保护。
 * 红线：明文凭据不出现在接口响应、日志、审计 detail 与 AI 对话中。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CredentialService {

    private final CredentialMapper credentialMapper;
    private final SourceMapper sourceMapper;
    private final CredentialCipher cipher;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final UserMapper userMapper;

    public List<AuthTypeSchema.AuthTypeDef> types() {
        return AuthTypeSchema.all();
    }

    public PageResult<CredentialView> page(long page, long pageSize, String keyword, String authType, String status) {
        Page<CredentialEntity> p = credentialMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<CredentialEntity>()
                        .like(StringUtils.hasText(keyword), CredentialEntity::getCredentialName, keyword)
                        .eq(StringUtils.hasText(authType), CredentialEntity::getAuthType, authType)
                        .eq(StringUtils.hasText(status), CredentialEntity::getStatus, status)
                        .orderByDesc(CredentialEntity::getCreateTime));
        List<CredentialEntity> records = p.getRecords();
        Map<String, Long> refCounts = referenceCounts(records.stream().map(CredentialEntity::getCredentialId).toList());
        Map<String, String> ownerNames = credentialOwnerNames(records);
        List<CredentialView> views = new ArrayList<>();
        for (CredentialEntity e : records) {
            views.add(toView(e, refCounts.getOrDefault(e.getCredentialId(), 0L), ownerNames.get(e.getOwnerId())));
        }
        PageResult<CredentialView> out = new PageResult<>();
        out.setTotal(p.getTotal());
        out.setPage(p.getCurrent());
        out.setPageSize(p.getSize());
        out.setList(views);
        return out;
    }

    public CredentialView get(String id) {
        CredentialEntity entity = require(id);
        return toView(entity, referenceCount(id), ownerName(entity.getOwnerId()));
    }

    @Transactional
    public CredentialView create(CredentialDTO dto) {
        String authType = AuthTypeSchema.normalize(dto.getAuthType());
        AuthTypeSchema.require(authType);
        Map<String, Object> incoming = asConfig(dto.getSecretConfig());
        AuthTypeSchema.validateRequired(authType, incoming);
        CredentialEntity entity = new CredentialEntity();
        entity.setCredentialId(Ids.id("cred_"));
        entity.setCredentialName(dto.getCredentialName().trim());
        entity.setAuthType(authType);
        entity.setTenantId("default");
        entity.setSecretConfig(write(AuthTypeSchema.mergeAndEncrypt(authType, incoming, Map.of(), cipher)));
        entity.setDescription(dto.getDescription());
        entity.setOwnerId(SecurityUtils.userId());
        entity.setStatus(StringUtils.hasText(dto.getStatus()) ? dto.getStatus() : "启用");
        entity.setExpireTime(dto.getExpireTime());
        credentialMapper.insert(entity);
        auditService.record("credential", "create", entity.getCredentialId(),
                "新建凭证：" + entity.getCredentialName() + "（" + authType + "）");
        return toView(entity, 0L, ownerName(entity.getOwnerId()));
    }

    @Transactional
    public CredentialView update(String id, CredentialDTO dto) {
        CredentialEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可编辑本人创建的凭证");
        String authType = AuthTypeSchema.normalize(dto.getAuthType());
        AuthTypeSchema.require(authType);
        Map<String, Object> incoming = asConfig(dto.getSecretConfig());
        Map<String, Object> existing = AuthTypeSchema.parse(objectMapper, entity.getSecretConfig());
        Map<String, Object> merged = AuthTypeSchema.mergeAndEncrypt(authType, incoming, existing, cipher);
        // 校验合并后的必填字段（保留旧密文场景也能通过）
        AuthTypeSchema.validateRequired(authType, merged);
        entity.setCredentialName(dto.getCredentialName().trim());
        entity.setAuthType(authType);
        entity.setSecretConfig(write(merged));
        entity.setDescription(dto.getDescription());
        if (StringUtils.hasText(dto.getStatus())) {
            entity.setStatus(dto.getStatus());
        }
        entity.setExpireTime(dto.getExpireTime());
        entity.setUpdateTime(LocalDateTime.now());
        credentialMapper.updateById(entity);
        auditService.record("credential", "update", id,
                "更新凭证：" + entity.getCredentialName() + "（" + authType + "）");
        return get(id);
    }

    @Transactional
    public CredentialView rotate(String id, CredentialDTO dto) {
        CredentialEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可轮换本人创建的凭证");
        String authType = entity.getAuthType();
        Map<String, Object> incoming = asConfig(dto.getSecretConfig());
        Map<String, Object> existing = AuthTypeSchema.parse(objectMapper, entity.getSecretConfig());
        Map<String, Object> merged = AuthTypeSchema.mergeAndEncrypt(authType, incoming, existing, cipher);
        AuthTypeSchema.validateRequired(authType, merged);
        entity.setSecretConfig(write(merged));
        entity.setLastCheckTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        credentialMapper.updateById(entity);
        auditService.record("credential", "rotate", id,
                "轮换凭证：" + entity.getCredentialName() + "（" + authType + "）");
        return get(id);
    }

    @Transactional
    public void delete(String id) {
        CredentialEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可删除本人创建的凭证");
        List<DataSourceEntity> refs = referencingSources(id);
        if (!refs.isEmpty()) {
            String names = refs.stream().map(DataSourceEntity::getSourceName)
                    .limit(5).collect(Collectors.joining("、"));
            throw BizException.conflict("凭证已被 " + refs.size() + " 个数据源引用（" + names + "），请先解绑后再删除");
        }
        credentialMapper.deleteById(id);
        auditService.record("credential", "delete", id, "删除凭证：" + entity.getCredentialName());
    }

    public List<Map<String, Object>> usages(String id) {
        require(id);
        List<DataSourceEntity> refs = referencingSources(id);
        Map<String, String> owners = sourceOwnerNames(refs);
        List<Map<String, Object>> out = new ArrayList<>();
        for (DataSourceEntity s : refs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sourceId", s.getSourceId());
            item.put("sourceName", s.getSourceName());
            item.put("sourceType", s.getSourceType());
            item.put("status", s.getStatus());
            item.put("ownerId", s.getOwnerId());
            item.put("ownerName", owners.getOrDefault(s.getOwnerId(), s.getOwnerId()));
            out.add(item);
        }
        return out;
    }

    /** 数据源列表/详情补充凭证摘要（不含密文/明文）。 */
    public Map<String, Object> summary(String credentialId) {
        CredentialView view = get(credentialId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("credentialId", view.getCredentialId());
        m.put("credentialName", view.getCredentialName());
        m.put("authType", view.getAuthType());
        m.put("authTypeLabel", view.getAuthTypeLabel());
        m.put("status", view.getStatus());
        m.put("maskedAccount", view.getMaskedAccount());
        return m;
    }

    /**
     * 运行时展开凭证：返回已解密字段（仅内存），供数据源运行时配置合并。
     * 校验启用状态、过期时间与允许的 authType 白名单。
     */
    public Map<String, Object> expandForRuntime(String credentialId, List<String> allowedAuthTypes) {
        CredentialEntity entity = require(credentialId);
        if (!"启用".equals(entity.getStatus())) {
            throw new IllegalStateException("凭证已停用：" + entity.getCredentialName());
        }
        if (entity.getExpireTime() != null && entity.getExpireTime().isBefore(LocalDateTime.now())) {
            throw new IllegalStateException("凭证已过期：" + entity.getCredentialName());
        }
        if (allowedAuthTypes != null && !allowedAuthTypes.isEmpty()
                && !allowedAuthTypes.contains(entity.getAuthType())) {
            throw new IllegalStateException("凭证认证类型 " + entity.getAuthType()
                    + " 与数据源允许的类型不匹配：" + allowedAuthTypes);
        }
        Map<String, Object> stored = AuthTypeSchema.parse(objectMapper, entity.getSecretConfig());
        return AuthTypeSchema.decrypt(entity.getAuthType(), stored, cipher);
    }

    /** 绑定数据源前的兼容性校验（存在/启用/未过期/authType 允许）。 */
    public CredentialEntity requireBindable(String credentialId, List<String> allowedAuthTypes) {
        CredentialEntity entity = require(credentialId);
        if (!"启用".equals(entity.getStatus())) {
            throw BizException.badRequest("凭证已停用，无法绑定数据源：" + entity.getCredentialName());
        }
        if (entity.getExpireTime() != null && entity.getExpireTime().isBefore(LocalDateTime.now())) {
            throw BizException.badRequest("凭证已过期，无法绑定数据源：" + entity.getCredentialName());
        }
        if (allowedAuthTypes != null && !allowedAuthTypes.isEmpty()
                && !allowedAuthTypes.contains(entity.getAuthType())) {
            throw BizException.badRequest("凭证认证类型 " + entity.getAuthType()
                    + " 不适用于该数据源类型，可选：" + String.join("/", allowedAuthTypes));
        }
        return entity;
    }

    public String authTypeOf(String credentialId) {
        CredentialEntity entity = require(credentialId);
        return entity.getAuthType();
    }

    /** 记录凭证最近使用时间（沙箱凭据租约签发等运行时使用）。 */
    public void markUsed(String credentialId) {
        if (!StringUtils.hasText(credentialId)) {
            return;
        }
        try {
            credentialMapper.update(null, new LambdaUpdateWrapper<CredentialEntity>()
                    .eq(CredentialEntity::getCredentialId, credentialId)
                    .set(CredentialEntity::getLastUsedTime, LocalDateTime.now()));
        } catch (Exception e) {
            log.warn("更新凭证最近使用时间失败 credentialId={}: {}", credentialId, e.getMessage());
        }
    }

    /**
     * 绑定选择器：启用、未过期且 authType 在白名单内的凭证摘要（不含密文/明文）。
     */
    public List<Map<String, Object>> bindableSummaries(List<String> allowedAuthTypes, int limit) {
        int safe = Math.max(1, Math.min(200, limit));
        List<CredentialEntity> list = credentialMapper.selectList(new LambdaQueryWrapper<CredentialEntity>()
                .eq(CredentialEntity::getStatus, "启用")
                .orderByDesc(CredentialEntity::getCreateTime)
                .last("LIMIT " + safe));
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (CredentialEntity e : list) {
            if (e.getExpireTime() != null && e.getExpireTime().isBefore(now)) {
                continue;
            }
            if (allowedAuthTypes != null && !allowedAuthTypes.isEmpty()
                    && !allowedAuthTypes.contains(e.getAuthType())) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("credentialId", e.getCredentialId());
            m.put("credentialName", e.getCredentialName());
            m.put("authType", e.getAuthType());
            try {
                m.put("authTypeLabel", AuthTypeSchema.require(e.getAuthType()).label());
            } catch (Exception ex) {
                m.put("authTypeLabel", e.getAuthType());
            }
            m.put("status", e.getStatus());
            m.put("maskedAccount", AuthTypeSchema.maskedAccount(e.getAuthType(),
                    AuthTypeSchema.parse(objectMapper, e.getSecretConfig())));
            m.put("expireTime", e.getExpireTime());
            out.add(m);
        }
        return out;
    }

    public CredentialEntity require(String id) {
        CredentialEntity entity = credentialMapper.selectById(id);
        if (entity == null) {
            throw BizException.notFound("凭证不存在：" + id);
        }
        return entity;
    }

    private long referenceCount(String credentialId) {
        return sourceMapper.selectCount(new LambdaQueryWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getCredentialRef, credentialId));
    }

    private Map<String, Long> referenceCounts(List<String> ids) {
        Map<String, Long> out = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        List<DataSourceEntity> sources = sourceMapper.selectList(new LambdaQueryWrapper<DataSourceEntity>()
                .select(DataSourceEntity::getCredentialRef)
                .in(DataSourceEntity::getCredentialRef, ids));
        for (DataSourceEntity s : sources) {
            if (s.getCredentialRef() != null) {
                out.merge(s.getCredentialRef(), 1L, Long::sum);
            }
        }
        return out;
    }

    private List<DataSourceEntity> referencingSources(String credentialId) {
        return sourceMapper.selectList(new LambdaQueryWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getCredentialRef, credentialId)
                .orderByDesc(DataSourceEntity::getCreateTime));
    }

    private Map<String, String> sourceOwnerNames(List<DataSourceEntity> list) {
        Set<String> ids = list.stream().map(DataSourceEntity::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, String> names = new HashMap<>();
        for (SysUser u : userMapper.selectBatchIds(new HashSet<>(ids))) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        return names;
    }

    private Map<String, String> ownerNames(CredentialEntity... entities) {
        Set<String> ids = new HashSet<>();
        for (CredentialEntity e : entities) {
            if (StringUtils.hasText(e.getOwnerId())) {
                ids.add(e.getOwnerId());
            }
        }
        Map<String, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        return names;
    }

    private Map<String, String> credentialOwnerNames(List<CredentialEntity> records) {
        return ownerNames(records.toArray(new CredentialEntity[0]));
    }

    private String ownerName(String ownerId) {
        if (!StringUtils.hasText(ownerId)) {
            return ownerId;
        }
        SysUser u = userMapper.selectById(ownerId);
        if (u == null) {
            return ownerId;
        }
        return StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername();
    }

    private CredentialView toView(CredentialEntity e, long referencedCount, String ownerName) {
        Map<String, Object> stored = AuthTypeSchema.parse(objectMapper, e.getSecretConfig());
        CredentialView v = new CredentialView();
        v.setCredentialId(e.getCredentialId());
        v.setCredentialName(e.getCredentialName());
        v.setAuthType(e.getAuthType());
        try {
            v.setAuthTypeLabel(AuthTypeSchema.require(e.getAuthType()).label());
        } catch (Exception ex) {
            v.setAuthTypeLabel(e.getAuthType());
        }
        v.setStatus(e.getStatus());
        v.setDescription(e.getDescription());
        v.setSecretConfig(AuthTypeSchema.maskConfig(e.getAuthType(), stored, objectMapper));
        v.setMaskedAccount(AuthTypeSchema.maskedAccount(e.getAuthType(), stored));
        v.setReferencedCount(referencedCount);
        v.setExpireTime(e.getExpireTime());
        v.setLastCheckTime(e.getLastCheckTime());
        v.setLastUsedTime(e.getLastUsedTime());
        v.setOwnerId(e.getOwnerId());
        v.setOwnerName(ownerName);
        v.setCreateTime(e.getCreateTime());
        v.setUpdateTime(e.getUpdateTime());
        return v;
    }

    private Map<String, Object> asConfig(Object raw) {
        if (raw == null) {
            throw BizException.badRequest("凭证配置不能为空");
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        if (raw instanceof String s) {
            if (!StringUtils.hasText(s)) {
                throw BizException.badRequest("凭证配置不能为空");
            }
            try {
                return objectMapper.readValue(s, new TypeReference<LinkedHashMap<String, Object>>() {
                });
            } catch (Exception e) {
                throw BizException.badRequest("凭证配置不是合法的 JSON 对象");
            }
        }
        throw BizException.badRequest("凭证配置必须是 JSON 对象");
    }

    private String write(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            throw new IllegalStateException("凭证配置序列化失败", e);
        }
    }
}
