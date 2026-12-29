package com.company.sdp.module.m2source.infrastructure;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 数据源配置编解码：兼容旧 conn_config 内联凭据，同时加密/掩码嵌套 headers 敏感键。
 * 加密范围：顶层 SECRET_KEYS + headers 中敏感请求头（Authorization/Cookie/Token/Key 等）。
 */
@Component
@RequiredArgsConstructor
public class SourceConfigCodec {

    public static final String MASK = "******";
    public static final List<String> SECRET_KEYS = List.of("password", "secret", "secretKey", "token", "apiKey");

    private final ObjectMapper objectMapper;
    private final CredentialCipher cipher;

    public Map<String, Object> parse(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    public String write(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            throw new IllegalStateException("配置序列化失败", e);
        }
    }

    /** 解密顶层凭据与嵌套 headers 敏感值（运行时/内部使用，禁止对外返回）。 */
    public Map<String, Object> decrypt(Map<String, Object> raw) {
        Map<String, Object> out = copy(raw);
        for (String key : SECRET_KEYS) {
            Object v = out.get(key);
            if (v instanceof String s && cipher.isEncrypted(s)) {
                out.put(key, cipher.decrypt(s));
            }
        }
        out.computeIfPresent("headers", (k, v) -> decryptHeaders(v));
        return out;
    }

    public Map<String, Object> decrypt(String json) {
        return decrypt(parse(json));
    }

    private Object decryptHeaders(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return raw;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            String key = String.valueOf(k);
            String text = v == null ? null : String.valueOf(v);
            if (text != null && cipher.isEncrypted(text)) {
                out.put(key, cipher.decrypt(text));
            } else {
                out.put(key, v);
            }
        });
        return out;
    }

    /**
     * 加密并合并旧值：顶层敏感键与 headers 敏感键中的 ****** 表示沿用旧密文；
     * 其他明文敏感值加密，已加密值不重复加密。
     */
    public String encryptMerging(Map<String, Object> incoming, Map<String, Object> existingEncrypted) {
        Map<String, Object> copy = copy(incoming);
        Map<String, Object> existing = existingEncrypted == null ? Map.of() : existingEncrypted;
        for (String key : SECRET_KEYS) {
            Object v = copy.get(key);
            if (v instanceof String s && MASK.equals(s)) {
                Object old = existing.get(key);
                if (old != null) {
                    copy.put(key, old);
                } else {
                    copy.remove(key);
                }
                continue;
            }
            if (v != null && StringUtils.hasText(String.valueOf(v))) {
                String text = String.valueOf(v);
                if (!cipher.isEncrypted(text)) {
                    copy.put(key, cipher.encrypt(text));
                }
            }
        }
        if (copy.get("headers") instanceof Map<?, ?> headers) {
            Map<String, Object> oldHeaders = existing.get("headers") instanceof Map<?, ?> old
                    ? copyMap(old) : Map.of();
            Map<String, Object> out = new LinkedHashMap<>();
            headers.forEach((k, v) -> {
                String name = String.valueOf(k);
                String text = v == null ? null : String.valueOf(v);
                if (!isSensitiveHeader(name)) {
                    out.put(name, v);
                    return;
                }
                if (text == null || text.isEmpty()) {
                    return;
                }
                if (MASK.equals(text)) {
                    Object old = oldHeaders.get(name);
                    if (old != null) {
                        out.put(name, old);
                    }
                    return;
                }
                out.put(name, cipher.isEncrypted(text) ? text : cipher.encrypt(text));
            });
            copy.put("headers", out);
        }
        return write(copy);
    }

    /** 展示掩码：顶层敏感键 ******，headers 敏感键值 ******（保留其余非敏感键）。 */
    public Map<String, Object> mask(Map<String, Object> raw) {
        Map<String, Object> out = copy(raw);
        for (String key : SECRET_KEYS) {
            if (out.get(key) != null) {
                out.put(key, MASK);
            }
        }
        if (out.get("headers") instanceof Map<?, ?> headers) {
            Map<String, Object> masked = new LinkedHashMap<>();
            headers.forEach((k, v) -> {
                String name = String.valueOf(k);
                masked.put(name, isSensitiveHeader(name) ? MASK : v);
            });
            out.put("headers", masked);
        }
        return out;
    }

    public Map<String, Object> mask(String json) {
        return mask(parse(json));
    }

    /** 敏感请求头判定：认证/令牌/密钥类头。 */
    public static boolean isSensitiveHeader(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("authorization") || lower.contains("cookie") || lower.contains("token")
                || lower.contains("secret") || lower.contains("api-key") || lower.contains("apikey")
                || lower.contains("x-api-key") || lower.contains("key") || lower.equals("auth")
                || lower.contains("auth");
    }

    private Map<String, Object> copy(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw != null) {
            raw.forEach((k, v) -> out.put(String.valueOf(k), v));
        }
        return out;
    }

    private Map<String, Object> copyMap(Map<?, ?> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }
}
