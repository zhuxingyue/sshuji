package com.company.sdp.module.agent.security;

import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迭代四：站内用户上下文透传签名。
 * 站内用户经 /api/v1/agent/** 调用 agent-service 时，平台用服务令牌对用户身份与权限做 HMAC-SHA256 签名；
 * agent-service 回调用 /api/v1/ai-tools/** 时原样带回，AgentToolAuthFilter 验签后还原真实用户，
 * 使工具层可复用 SecurityUtils 做本人/管理员归属校验与功能权限校验（服务身份不再拥有隐式超级权限）。
 */
@Component
public class AgentContextService {

    public static final String HEADER_CONTEXT = "X-Agent-User-Context";
    public static final String HEADER_SIG = "X-Agent-User-Sig";
    private static final String HMAC_ALG = "HmacSHA256";

    private final ObjectMapper objectMapper;
    private final String token;

    public AgentContextService(ObjectMapper objectMapper,
                               @Value("${sdp.agent-tools.token:}") String token) {
        this.objectMapper = objectMapper;
        this.token = token;
    }

    /** 生成透传用户上下文的请求头；服务令牌未配置时返回空（工具层按旧服务身份降级）。 */
    public Map<String, String> signHeaders(UserPrincipal principal) {
        if (principal == null || !StringUtils.hasText(principal.getUserId()) || !StringUtils.hasText(token)) {
            return Map.of();
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", principal.getUserId());
        payload.put("username", principal.getUsername());
        payload.put("realName", principal.getRealName());
        payload.put("roles", principal.getRoles() == null ? List.of() : principal.getRoles());
        payload.put("permissions", principal.getPermissions() == null ? List.of() : principal.getPermissions());
        try {
            String json = objectMapper.writeValueAsString(payload);
            String b64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(json.getBytes(StandardCharsets.UTF_8));
            return Map.of(HEADER_CONTEXT, b64, HEADER_SIG, hmac(b64));
        } catch (Exception e) {
            throw new IllegalStateException("生成 Agent 用户上下文失败", e);
        }
    }

    /** 校验签名并还原用户主体；签名缺失/不合法返回 null。 */
    public UserPrincipal verify(String contextB64, String signature) {
        if (!StringUtils.hasText(contextB64) || !StringUtils.hasText(signature) || !StringUtils.hasText(token)) {
            return null;
        }
        String expected = hmac(contextB64.trim());
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        try {
            byte[] raw = Base64.getUrlDecoder().decode(contextB64.trim());
            Map<String, Object> map = objectMapper.readValue(raw, new TypeReference<LinkedHashMap<String, Object>>() {
            });
            String userId = str(map.get("userId"));
            if (!StringUtils.hasText(userId)) {
                return null;
            }
            UserPrincipal principal = new UserPrincipal();
            principal.setUserId(userId);
            principal.setUsername(str(map.get("username")));
            principal.setRealName(str(map.get("realName")));
            principal.setRoles(new LinkedHashSet<>(list(map.get("roles"))));
            principal.setPermissions(new LinkedHashSet<>(list(map.get("permissions"))));
            return principal;
        } catch (Exception e) {
            return null;
        }
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), HMAC_ALG));
            byte[] out = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte b : out) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算 Agent 用户上下文签名失败", e);
        }
    }

    private String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private Set<String> list(Object v) {
        Set<String> out = new LinkedHashSet<>();
        if (v instanceof List<?> items) {
            for (Object item : items) {
                if (item != null && StringUtils.hasText(String.valueOf(item))) {
                    out.add(String.valueOf(item));
                }
            }
        }
        return out;
    }
}
