package com.company.sdp.module.m3auth.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.Ids;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.company.sdp.module.m3auth.entity.SsoProvider;
import com.company.sdp.module.m3auth.entity.SysRole;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.entity.SysUserRole;
import com.company.sdp.module.m3auth.mapper.RoleMapper;
import com.company.sdp.module.m3auth.mapper.SsoProviderMapper;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.m3auth.mapper.UserRoleMapper;
import com.company.sdp.security.JwtService;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迭代二（FR-04/SSO）：企业 SSO 提供方配置与 OIDC 授权码登录。
 * 登录流程：authorize 生成 state 与授权地址 → IdP 回调携带 code/state → callback 换取令牌与用户信息
 * → 按 usernameClaim 映射本地账号（支持 autoProvision 自动建号与 roleMap/defaultRole 角色映射）→ 签发 JWT。
 * SAML 提供方保留配置与入口占位，在线登录需对接 IdP 发起，当前返回明确提示。
 */
@Slf4j
@Service
public class SsoService {

    private static final java.util.Set<String> PROVIDER_TYPES = java.util.Set.of("OIDC", "SAML");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long STATE_TTL_SECONDS = 600;

    private final SsoProviderMapper providerMapper;
    private final UserMapper userMapper;
    private final UserRoleMapper userRoleMapper;
    private final RoleMapper roleMapper;
    private final AuthAppService authAppService;
    private final JwtService jwtService;
    private final CredentialCipher credentialCipher;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    private final Map<String, StateEntry> localStates = new ConcurrentHashMap<>();

    public SsoService(SsoProviderMapper providerMapper,
                      UserMapper userMapper,
                      UserRoleMapper userRoleMapper,
                      RoleMapper roleMapper,
                      AuthAppService authAppService,
                      JwtService jwtService,
                      CredentialCipher credentialCipher,
                      PasswordEncoder passwordEncoder,
                      AuditService auditService,
                      ObjectMapper objectMapper,
                      @Qualifier("stringRedisTemplate") StringRedisTemplate redisTemplate,
                      @Value("${sdp.redis.enabled:true}") boolean redisEnabled) {
        this.providerMapper = providerMapper;
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.roleMapper = roleMapper;
        this.authAppService = authAppService;
        this.jwtService = jwtService;
        this.credentialCipher = credentialCipher;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
        this.redisEnabled = redisEnabled;
    }

    // ---------------- 登录页展示 ----------------

    /** 登录页可见的已启用提供方。 */
    public List<Map<String, Object>> publicProviders() {
        List<SsoProvider> list = providerMapper.selectList(new LambdaQueryWrapper<SsoProvider>()
                .eq(SsoProvider::getEnabled, 1)
                .orderByAsc(SsoProvider::getCreateTime));
        List<Map<String, Object>> out = new ArrayList<>();
        for (SsoProvider p : list) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("providerId", p.getProviderId());
            vo.put("providerName", p.getProviderName());
            vo.put("providerType", p.getProviderType());
            out.add(vo);
        }
        return out;
    }

    // ---------------- 管理端 CRUD ----------------

    public List<SsoProvider> adminList() {
        List<SsoProvider> list = providerMapper.selectList(new LambdaQueryWrapper<SsoProvider>()
                .orderByDesc(SsoProvider::getCreateTime));
        list.forEach(this::fillConfigMap);
        return list;
    }

    public SsoProvider create(SsoProvider input) {
        if (input == null || !StringUtils.hasText(input.getProviderName())) {
            throw BizException.badRequest("提供方名称不能为空");
        }
        SsoProvider entity = new SsoProvider();
        entity.setProviderId(Ids.id("sso"));
        entity.setProviderName(input.getProviderName().trim());
        entity.setProviderType(normalizeType(input.getProviderType()));
        entity.setIssuer(trimToNull(input.getIssuer()));
        entity.setClientId(trimToNull(input.getClientId()));
        if (StringUtils.hasText(input.getClientSecret())) {
            entity.setClientSecret(credentialCipher.encrypt(input.getClientSecret().trim()));
        }
        entity.setConfig(normalizeConfig(input.getConfig(), entity.getProviderType(), input.getEnabled() == 1));
        entity.setEnabled(input.getEnabled() != null && input.getEnabled() == 1 ? 1 : 0);
        LocalDateTime now = LocalDateTime.now();
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        providerMapper.insert(entity);
        auditService.record("auth", "sso_create", entity.getProviderId(),
                "新增 SSO 提供方：" + entity.getProviderName() + "（" + entity.getProviderType() + "）");
        return fillConfigMap(entity);
    }

    public SsoProvider update(String providerId, SsoProvider patch) {
        SsoProvider existing = require(providerId);
        boolean touched = false;
        if (patch != null) {
            if (patch.getProviderName() != null) {
                if (!StringUtils.hasText(patch.getProviderName())) {
                    throw BizException.badRequest("提供方名称不能为空");
                }
                existing.setProviderName(patch.getProviderName().trim());
                touched = true;
            }
            if (patch.getProviderType() != null) {
                existing.setProviderType(normalizeType(patch.getProviderType()));
                touched = true;
            }
            if (patch.getIssuer() != null) {
                existing.setIssuer(trimToNull(patch.getIssuer()));
                touched = true;
            }
            if (patch.getClientId() != null) {
                existing.setClientId(trimToNull(patch.getClientId()));
                touched = true;
            }
            if (StringUtils.hasText(patch.getClientSecret())) {
                existing.setClientSecret(credentialCipher.encrypt(patch.getClientSecret().trim()));
                touched = true;
            }
            if (patch.getConfig() != null) {
                existing.setConfig(normalizeConfig(patch.getConfig(), existing.getProviderType(),
                        existing.getEnabled() != null && existing.getEnabled() == 1));
                touched = true;
            }
            if (patch.getEnabled() != null) {
                existing.setEnabled(patch.getEnabled() == 1 ? 1 : 0);
                touched = true;
            }
        }
        if (!touched) {
            throw BizException.badRequest("未提供任何更新字段");
        }
        normalizeConfig(existing.getConfig(), existing.getProviderType(), existing.getEnabled() == 1);
        existing.setUpdateTime(LocalDateTime.now());
        providerMapper.updateById(existing);
        auditService.record("auth", "sso_update", providerId,
                "更新 SSO 提供方：" + existing.getProviderName() + "，启用=" + existing.getEnabled());
        return fillConfigMap(existing);
    }

    public SsoProvider toggle(String providerId, boolean enabled) {
        SsoProvider existing = require(providerId);
        if (enabled) {
            normalizeConfig(existing.getConfig(), existing.getProviderType(), true);
        }
        existing.setEnabled(enabled ? 1 : 0);
        existing.setUpdateTime(LocalDateTime.now());
        providerMapper.updateById(existing);
        auditService.record("auth", "sso_toggle", providerId, (enabled ? "启用" : "停用") + " SSO 提供方");
        return fillConfigMap(existing);
    }

    public void delete(String providerId) {
        SsoProvider existing = require(providerId);
        providerMapper.deleteById(providerId);
        auditService.record("auth", "sso_delete", providerId, "删除 SSO 提供方：" + existing.getProviderName());
    }

    // ---------------- OIDC 登录流程 ----------------

    /** 生成授权地址与 state；redirectUri 优先使用前端传入（需与 IdP 登记一致）。 */
    public Map<String, Object> authorize(String providerId, String redirectUriOverride) {
        SsoProvider provider = requireEnabled(providerId);
        if (!"OIDC".equals(provider.getProviderType())) {
            throw BizException.badRequest("SAML 提供方需由 IdP 发起登录，当前仅支持 OIDC 授权码流程");
        }
        Map<String, Object> config = readConfig(provider.getConfig());
        String authorizeUrl = str(config.get("authorizeUrl"));
        if (!StringUtils.hasText(authorizeUrl)) {
            throw BizException.conflict("SSO 提供方未配置 authorizeUrl");
        }
        String redirectUri = StringUtils.hasText(redirectUriOverride) ? redirectUriOverride.trim()
                : str(config.get("redirectUrl"));
        if (!StringUtils.hasText(redirectUri)) {
            throw BizException.badRequest("缺少 redirectUri：请在请求中传入或配置 redirectUrl");
        }
        String state = randomHex(16);
        storeState(state, providerId + "|" + redirectUri);
        String scope = StringUtils.hasText(str(config.get("scope"))) ? str(config.get("scope")) : "openid profile email";
        StringBuilder url = new StringBuilder(authorizeUrl);
        url.append(authorizeUrl.contains("?") ? "&" : "?");
        url.append("response_type=code");
        url.append("&client_id=").append(enc(provider.getClientId()));
        url.append("&redirect_uri=").append(enc(redirectUri));
        url.append("&scope=").append(enc(scope));
        url.append("&state=").append(enc(state));
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("providerId", providerId);
        vo.put("providerName", provider.getProviderName());
        vo.put("authorizeUrl", url.toString());
        vo.put("state", state);
        vo.put("redirectUri", redirectUri);
        return vo;
    }

    /** 回调：校验 state → 换取 access_token → 读取用户信息 → 映射/自动建号 → 签发 JWT。 */
    public Map<String, Object> callback(String providerId, String code, String state) {
        SsoProvider provider = requireEnabled(providerId);
        if ("SAML".equals(provider.getProviderType())) {
            throw BizException.badRequest("SAML 回调暂未开放，请使用 OIDC 提供方");
        }
        if (!StringUtils.hasText(code)) {
            throw BizException.badRequest("缺少授权码 code");
        }
        if (!StringUtils.hasText(state)) {
            throw new BizException(ErrorCode.FORBIDDEN, "缺少 state 参数");
        }
        String stored = consumeState(state);
        if (stored == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "SSO state 校验失败或已过期，请重新发起登录");
        }
        String[] parts = stored.split("\\|", 2);
        if (!providerId.equals(parts[0])) {
            throw new BizException(ErrorCode.FORBIDDEN, "SSO state 与提供方不匹配");
        }
        String redirectUri = parts.length > 1 ? parts[1] : null;
        Map<String, Object> config = readConfig(provider.getConfig());
        String tokenUrl = str(config.get("tokenUrl"));
        String userInfoUrl = str(config.get("userInfoUrl"));
        if (!StringUtils.hasText(tokenUrl) || !StringUtils.hasText(userInfoUrl)) {
            throw BizException.conflict("SSO 提供方未配置 tokenUrl / userInfoUrl");
        }
        String clientSecret = credentialCipher.decrypt(provider.getClientSecret());
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("client_id", provider.getClientId() == null ? "" : provider.getClientId());
        form.put("client_secret", clientSecret == null ? "" : clientSecret);
        if (StringUtils.hasText(redirectUri)) {
            form.put("redirect_uri", redirectUri);
        }
        String tokenBody = postForm(tokenUrl, form);
        Map<String, Object> tokenJson = readJsonMap(tokenBody);
        String accessToken = str(tokenJson.get("access_token"));
        if (!StringUtils.hasText(accessToken)) {
            String err = str(tokenJson.get("error_description"));
            if (!StringUtils.hasText(err)) {
                err = str(tokenJson.get("error"));
            }
            throw new BizException(ErrorCode.UNAUTHORIZED,
                    "SSO 换取令牌失败" + (StringUtils.hasText(err) ? "：" + err : "：未返回 access_token"));
        }
        Map<String, Object> userInfo = readJsonMap(getWithBearer(userInfoUrl, accessToken));
        String usernameClaim = StringUtils.hasText(str(config.get("usernameClaim")))
                ? str(config.get("usernameClaim")) : "preferred_username";
        String username = firstNonBlank(userInfo,
                usernameClaim, "preferred_username", "username", "email", "sub");
        if (!StringUtils.hasText(username)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "SSO 用户信息缺少用户名标识（claim：" + usernameClaim + "）");
        }
        String subject = firstNonBlank(userInfo, "sub", usernameClaim, "username", "email");
        String ssoSubject = providerId + ":" + (StringUtils.hasText(subject) ? subject : username);

        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getSsoSubject, ssoSubject).last("limit 1"));
        if (user == null) {
            user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getUsername, username).last("limit 1"));
        }
        LocalDateTime now = LocalDateTime.now();
        if (user == null) {
            if (!autoProvision(config)) {
                throw new BizException(ErrorCode.FORBIDDEN, "SSO 账号尚未开通，请联系管理员：" + username);
            }
            user = new SysUser();
            user.setUserId(Ids.id("U"));
            user.setUsername(uniqueUsername(username));
            user.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
            user.setRealName(firstNonBlank(userInfo, "name", "nickname", "preferred_username", "username"));
            user.setEmail(str(userInfo.get("email")));
            user.setStatus("启用");
            user.setSsoSubject(ssoSubject);
            user.setPwdFailCount(0);
            user.setCreateTime(now);
            user.setUpdateTime(now);
            userMapper.insert(user);
            assignDefaultRole(user.getUserId(), resolveRole(config, userInfo));
            auditService.record("auth", "sso_provision", user.getUserId(),
                    "SSO 自动开通账号：" + user.getUsername() + "（提供方 " + providerId + "）");
        } else {
            if (!"启用".equals(user.getStatus())) {
                throw new BizException(ErrorCode.FORBIDDEN, "账号已停用，请联系管理员");
            }
            SysUser update = new SysUser();
            update.setUserId(user.getUserId());
            update.setLastLoginTime(now);
            update.setPwdFailCount(0);
            if (!StringUtils.hasText(user.getSsoSubject())) {
                update.setSsoSubject(ssoSubject);
                user.setSsoSubject(ssoSubject);
            }
            userMapper.updateById(update);
        }
        UserPrincipal principal = authAppService.loadPrincipal(user.getUserId());
        String token = jwtService.issue(principal);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("token", token);
        vo.put("expiresIn", jwtService.getExpireMillis() / 1000);
        vo.put("user", principal);
        vo.put("providerId", providerId);
        auditService.record("auth", "sso_login", user.getUserId(),
                "SSO 登录成功：" + user.getUsername() + "（提供方 " + providerId + "）");
        return vo;
    }

    /** 单点登出地址（IdP 配置 logoutUrl 时返回）。 */
    public Map<String, Object> logoutUrl(String providerId, String postLogoutRedirectUri) {
        SsoProvider provider = require(providerId);
        Map<String, Object> config = readConfig(provider.getConfig());
        String logoutUrl = str(config.get("logoutUrl"));
        Map<String, Object> vo = new LinkedHashMap<>();
        if (!StringUtils.hasText(logoutUrl)) {
            vo.put("logoutUrl", null);
            vo.put("message", "该提供方未配置单点登出地址，仅清除本地登录态");
            return vo;
        }
        StringBuilder sb = new StringBuilder(logoutUrl);
        if (StringUtils.hasText(postLogoutRedirectUri)) {
            sb.append(logoutUrl.contains("?") ? "&" : "?")
                    .append("post_logout_redirect_uri=").append(enc(postLogoutRedirectUri));
        }
        vo.put("logoutUrl", sb.toString());
        return vo;
    }

    // ---------------- 内部实现 ----------------

    private SsoProvider require(String providerId) {
        SsoProvider provider = providerMapper.selectById(providerId);
        if (provider == null) {
            throw BizException.notFound("SSO 提供方不存在：" + providerId);
        }
        return provider;
    }

    private SsoProvider requireEnabled(String providerId) {
        SsoProvider provider = require(providerId);
        if (provider.getEnabled() == null || provider.getEnabled() != 1) {
            throw BizException.forbidden("SSO 提供方未启用：" + provider.getProviderName());
        }
        return provider;
    }

    private String normalizeType(String type) {
        String t = StringUtils.hasText(type) ? type.trim().toUpperCase() : "OIDC";
        if (!PROVIDER_TYPES.contains(t)) {
            throw BizException.badRequest("提供方类型非法，可选值：" + PROVIDER_TYPES);
        }
        return t;
    }

    private String normalizeConfig(String config, String providerType, boolean requireOidcUrls) {
        Map<String, Object> map = readConfig(config);
        if (requireOidcUrls && "OIDC".equals(providerType)) {
            for (String key : List.of("authorizeUrl", "tokenUrl", "userInfoUrl")) {
                if (!StringUtils.hasText(str(map.get(key)))) {
                    throw BizException.badRequest("启用 OIDC 提供方必须配置 " + key);
                }
            }
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            throw BizException.badRequest("config 序列化失败");
        }
    }

    private Map<String, Object> readConfig(String config) {
        if (!StringUtils.hasText(config)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(config, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            throw BizException.badRequest("config 必须是合法 JSON 对象");
        }
    }

    private SsoProvider fillConfigMap(SsoProvider provider) {
        try {
            provider.setConfigMap(readConfig(provider.getConfig()));
        } catch (Exception e) {
            provider.setConfigMap(new LinkedHashMap<>());
        }
        // clientSecret 已通过 @JsonProperty(WRITE_ONLY) 避免序列化
        return provider;
    }

    private boolean autoProvision(Map<String, Object> config) {
        Object v = config.get("autoProvision");
        if (v == null) {
            return true;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        return !"false".equalsIgnoreCase(String.valueOf(v));
    }

    private String resolveRole(Map<String, Object> config, Map<String, Object> userInfo) {
        String defaultRole = StringUtils.hasText(str(config.get("defaultRole")))
                ? str(config.get("defaultRole")) : "r_submitter";
        Object roleMapRaw = config.get("roleMap");
        if (!(roleMapRaw instanceof Map<?, ?> roleMap) || roleMap.isEmpty()) {
            return existingRoleOrFallback(defaultRole);
        }
        Object claim = userInfo.get("roles");
        if (claim == null) {
            claim = userInfo.get("groups");
        }
        List<String> values = new ArrayList<>();
        if (claim instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    values.add(String.valueOf(o));
                }
            }
        } else if (claim != null) {
            for (String s : String.valueOf(claim).split("[,;\\s]+")) {
                if (StringUtils.hasText(s)) {
                    values.add(s.trim());
                }
            }
        }
        for (String value : values) {
            Object mapped = roleMap.get(value);
            if (mapped != null && StringUtils.hasText(String.valueOf(mapped))) {
                String candidate = String.valueOf(mapped).trim();
                if (roleMapper.selectById(candidate) != null) {
                    return candidate;
                }
            }
        }
        return existingRoleOrFallback(defaultRole);
    }

    private String existingRoleOrFallback(String roleId) {
        if (StringUtils.hasText(roleId) && roleMapper.selectById(roleId) != null) {
            return roleId;
        }
        SysRole fallback = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                .orderByAsc(SysRole::getRoleId).last("limit 1")).stream().findFirst().orElse(null);
        if (fallback == null) {
            throw BizException.conflict("系统未配置任何角色，无法开通 SSO 账号");
        }
        return fallback.getRoleId();
    }

    private void assignDefaultRole(String userId, String roleId) {
        Long exists = userRoleMapper.selectCount(new LambdaQueryWrapper<SysUserRole>()
                .eq(SysUserRole::getUserId, userId).eq(SysUserRole::getRoleId, roleId));
        if (exists != null && exists > 0) {
            return;
        }
        SysUserRole ur = new SysUserRole();
        ur.setUserId(userId);
        ur.setRoleId(roleId);
        ur.setGrantTime(LocalDateTime.now());
        userRoleMapper.insert(ur);
    }

    private String uniqueUsername(String base) {
        String candidate = base;
        int suffix = 1;
        while (userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, candidate)) > 0) {
            candidate = base + "_" + suffix++;
            if (suffix > 100) {
                candidate = base + "_" + randomHex(4);
                break;
            }
        }
        return candidate;
    }

    private String firstNonBlank(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            if (!StringUtils.hasText(key)) {
                continue;
            }
            Object v = map.get(key);
            if (v != null && StringUtils.hasText(String.valueOf(v))) {
                return String.valueOf(v).trim();
            }
        }
        return null;
    }

    private String postForm(String url, Map<String, String> form) {
        try {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<String, String> e : form.entrySet()) {
                parts.add(enc(e.getKey()) + "=" + enc(e.getValue() == null ? "" : e.getValue()));
            }
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(String.join("&", parts), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BizException(ErrorCode.UNAUTHORIZED,
                        "SSO 令牌端点返回 HTTP " + resp.statusCode() + "：" + truncate(resp.body(), 200));
            }
            return resp.body();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "SSO 令牌端点不可达：" + e.getMessage());
        }
    }

    private String getWithBearer(String url, String accessToken) {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BizException(ErrorCode.UNAUTHORIZED,
                        "SSO 用户信息端点返回 HTTP " + resp.statusCode());
            }
            return resp.body();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "SSO 用户信息端点不可达：" + e.getMessage());
        }
    }

    private Map<String, Object> readJsonMap(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "SSO 端点返回非 JSON 响应");
        }
    }

    // ---------------- state 存储（Redis 优先，进程内降级） ----------------

    private void storeState(String state, String value) {
        String key = "sdp:sso:state:" + state;
        if (redisEnabled) {
            try {
                redisTemplate.opsForValue().set(key, value, Duration.ofSeconds(STATE_TTL_SECONDS));
                return;
            } catch (Exception e) {
                log.warn("SSO state 写入 Redis 失败，降级本地缓存：{}", e.getMessage());
            }
        }
        long now = System.currentTimeMillis();
        localStates.entrySet().removeIf(en -> en.getValue().expireAt < now);
        localStates.put(key, new StateEntry(value, now + STATE_TTL_SECONDS * 1000));
    }

    private String consumeState(String state) {
        String key = "sdp:sso:state:" + state;
        if (redisEnabled) {
            try {
                String value = redisTemplate.opsForValue().get(key);
                if (value != null) {
                    redisTemplate.delete(key);
                    return value;
                }
                return null;
            } catch (Exception e) {
                log.warn("SSO state 读取 Redis 失败，降级本地缓存：{}", e.getMessage());
            }
        }
        StateEntry entry = localStates.remove(key);
        if (entry == null || entry.expireAt < System.currentTimeMillis()) {
            return null;
        }
        return entry.value;
    }

    private String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    private record StateEntry(String value, long expireAt) {
    }
}
