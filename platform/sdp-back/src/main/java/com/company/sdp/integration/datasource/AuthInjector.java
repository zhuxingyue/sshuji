package com.company.sdp.integration.datasource;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 凭证展开注入（AuthInjector）：按 authType 将已解密凭证展开为适配器可读的扁平键。
 * 仅在内存中运行，不落盘、不打印日志；覆盖合并顺序为 connection < credential 展开。
 */
@Component
public class AuthInjector {

    public static final String AUTH_QUERY_KEY = "__sdp_auth_query";

    /**
     * 将凭证字段展开进运行时配置（不修改入参，返回需合并的增量 Map）。
     * 展开键约定：
     *  - DB_PASSWORD: username / password
     *  - BASIC/BEARER/SERVICE_TOKEN/CUSTOM_HEADERS: headers{} 合并
     *  - API_KEY: header 模式合并 headers；query 模式写入 queryParams 与 __sdp_auth_query
     *  - AK_SK/OAUTH2: 保留语义字段（签名/刷新能力预留）
     */
    public Map<String, Object> expand(String authType, Map<String, Object> credential) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (credential == null || credential.isEmpty()) {
            return out;
        }
        String type = authType == null ? "NONE" : authType.trim().toUpperCase(Locale.ROOT);
        switch (type) {
            case "DB_PASSWORD" -> {
                putIfText(out, "username", credential.get("username"));
                putIfText(out, "password", credential.get("password"));
            }
            case "BASIC" -> {
                putIfText(out, "username", credential.get("username"));
                putIfText(out, "password", credential.get("password"));
                String user = text(credential.get("username"));
                String pass = text(credential.get("password"));
                if (user != null || pass != null) {
                    String encoded = Base64.getEncoder().encodeToString(
                            ((user == null ? "" : user) + ":" + (pass == null ? "" : pass)).getBytes(StandardCharsets.UTF_8));
                    out.put("headers", headers(Map.of("Authorization", "Basic " + encoded)));
                }
            }
            case "BEARER" -> {
                String token = text(credential.get("token"));
                if (token != null) {
                    out.put("headers", headers(Map.of("Authorization", "Bearer " + token)));
                }
            }
            case "API_KEY" -> {
                String in = text(credential.get("in"));
                String name = text(credential.get("name"));
                String value = text(credential.get("value"));
                if (name != null && value != null) {
                    if ("query".equalsIgnoreCase(in)) {
                        out.put("queryParams", mapOf(name, value));
                        out.put(AUTH_QUERY_KEY, mapOf(name, value));
                    } else {
                        out.put("headers", headers(Map.of(name, value)));
                    }
                }
            }
            case "SERVICE_TOKEN" -> {
                String token = text(credential.get("token"));
                String headerName = text(credential.get("headerName"));
                if (token != null) {
                    out.put("headers", headers(Map.of(
                            StringUtils.hasText(headerName) ? headerName : "X-Service-Token", token)));
                }
            }
            case "CUSTOM_HEADERS" -> {
                Object raw = credential.get("headers");
                if (raw instanceof Map<?, ?> map) {
                    Map<String, Object> merged = new LinkedHashMap<>();
                    map.forEach((k, v) -> {
                        String val = text(v);
                        if (k != null && val != null) {
                            merged.put(String.valueOf(k), val);
                        }
                    });
                    if (!merged.isEmpty()) {
                        out.put("headers", merged);
                    }
                }
            }
            case "AK_SK" -> {
                putIfText(out, "accessKeyId", credential.get("accessKeyId"));
                putIfText(out, "secret", credential.get("secret"));
                putIfText(out, "region", credential.get("region"));
            }
            case "OAUTH2" -> {
                putIfText(out, "clientId", credential.get("clientId"));
                putIfText(out, "clientSecret", credential.get("clientSecret"));
                putIfText(out, "tokenUrl", credential.get("tokenUrl"));
                putIfText(out, "refreshToken", credential.get("refreshToken"));
            }
            default -> {
                // NONE / 未知：不注入
            }
        }
        return out;
    }

    private Map<String, Object> headers(Map<String, String> values) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.putAll(values);
        return m;
    }

    private Map<String, Object> mapOf(String k, String v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(k, v);
        return m;
    }

    private void putIfText(Map<String, Object> out, String key, Object value) {
        String s = text(value);
        if (s != null) {
            out.put(key, s);
        }
    }

    private String text(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v);
        return s.isEmpty() ? null : s;
    }

    /** 工具：按白名单读取 query 参数（兼容扩展）。 */
    public static Map<String, String> stringMap(Object raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    out.put(String.valueOf(k), String.valueOf(v));
                }
            });
        }
        return out;
    }

    public static Map<String, Object> mergeHeaders(Map<String, Object> base, Map<String, Object> overlay) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (base != null) {
            base.forEach((k, v) -> merged.put(String.valueOf(k), v));
        }
        if (overlay != null) {
            overlay.forEach((k, v) -> merged.put(String.valueOf(k), v));
        }
        return merged;
    }

    public static List<String> headerKeys(Map<String, Object> config) {
        Object raw = config == null ? null : config.get("headers");
        if (raw instanceof Map<?, ?> map) {
            return map.keySet().stream().map(String::valueOf).toList();
        }
        return List.of();
    }
}
