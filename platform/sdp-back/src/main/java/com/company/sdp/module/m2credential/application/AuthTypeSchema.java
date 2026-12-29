package com.company.sdp.module.m2credential.application;

import com.company.sdp.common.BizException;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 认证类型声明（由凭证中心统一下发，不写死在数据源校验里）：
 * 每个 authType 声明字段、敏感字段（★=加密存储）与运行时展开方式。
 */
public final class AuthTypeSchema {

    public static final String MASK = "******";

    private AuthTypeSchema() {
    }

    public record FieldDef(String key, String label, String type, boolean required, boolean secret,
                           String placeholder, List<String> options) {
    }

    public record AuthTypeDef(String authType, String label, String description, List<FieldDef> fields) {
    }

    private static FieldDef field(String key, String label, String type, boolean required, boolean secret, String placeholder) {
        return new FieldDef(key, label, type, required, secret, placeholder, null);
    }

    private static FieldDef field(String key, String label, String type, boolean required, boolean secret, String placeholder, List<String> options) {
        return new FieldDef(key, label, type, required, secret, placeholder, options);
    }

    private static final List<AuthTypeDef> DEFS = List.of(
            new AuthTypeDef("NONE", "无认证", "公开接口 / 公开文件，无需凭据", List.of()),
            new AuthTypeDef("DB_PASSWORD", "数据库账号密码", "JDBC 账号 + 密码（数据库数据源）", List.of(
                    field("username", "用户名", "string", true, false, "数据库只读账号"),
                    field("password", "密码", "password", true, true, "数据库密码"))),
            new AuthTypeDef("BASIC", "HTTP Basic", "Authorization: Basic base64(username:password)", List.of(
                    field("username", "用户名", "string", true, false, "Basic 用户名"),
                    field("password", "密码", "password", true, true, "Basic 密码"))),
            new AuthTypeDef("BEARER", "Bearer Token", "Authorization: Bearer <token>", List.of(
                    field("token", "访问令牌", "password", true, true, "Bearer Token"))),
            new AuthTypeDef("API_KEY", "API Key", "按指定请求头或查询参数注入 API Key", List.of(
                    field("in", "注入位置", "select", true, false, null, List.of("header", "query")),
                    field("name", "参数名", "string", true, false, "例如 X-Api-Key"),
                    field("value", "参数值", "password", true, true, "API Key 值"))),
            new AuthTypeDef("AK_SK", "AccessKey / Secret", "云厂商或对象存储 AK/SK（签名能力预留）", List.of(
                    field("accessKeyId", "AccessKey ID", "string", true, false, "AK"),
                    field("secret", "Secret", "password", true, true, "SK"),
                    field("region", "Region", "string", false, false, "例如 cn-shanghai"))),
            new AuthTypeDef("SERVICE_TOKEN", "服务令牌", "采集服务请求头令牌", List.of(
                    field("headerName", "请求头名称", "string", false, false, "默认 X-Service-Token"),
                    field("token", "服务令牌", "password", true, true, "服务令牌"))),
            new AuthTypeDef("CUSTOM_HEADERS", "自定义请求头", "统一合并到 HTTP 请求头，所有值加密存储", List.of(
                    field("headers", "请求头", "headers", true, true, "键值对，例如 Authorization: Bearer xxx"))),
            new AuthTypeDef("OAUTH2", "OAuth2（预留）", "自动刷新令牌（预留，暂不参与运行时注入）", List.of(
                    field("clientId", "Client ID", "string", true, false, "client_id"),
                    field("clientSecret", "Client Secret", "password", true, true, "client_secret"),
                    field("tokenUrl", "Token URL", "string", false, false, "https://.../oauth/token"),
                    field("refreshToken", "Refresh Token", "password", false, true, "refresh_token")))
    );

    private static final Map<String, AuthTypeDef> INDEX = new LinkedHashMap<>();

    static {
        for (AuthTypeDef d : DEFS) {
            INDEX.put(d.authType(), d);
        }
    }

    public static List<AuthTypeDef> all() {
        return DEFS;
    }

    public static AuthTypeDef require(String authType) {
        String code = authType == null ? "" : authType.trim().toUpperCase(Locale.ROOT);
        AuthTypeDef def = INDEX.get(code);
        if (def == null) {
            throw BizException.badRequest("不支持的认证类型：" + authType);
        }
        return def;
    }

    public static boolean supports(String authType) {
        return authType != null && INDEX.containsKey(authType.trim().toUpperCase(Locale.ROOT));
    }

    public static String normalize(String authType) {
        return authType == null ? "" : authType.trim().toUpperCase(Locale.ROOT);
    }

    public static List<FieldDef> fields(String authType) {
        return require(authType).fields();
    }

    public static List<String> secretKeys(String authType) {
        List<String> keys = new ArrayList<>();
        for (FieldDef f : fields(authType)) {
            if (f.secret()) {
                keys.add(f.key());
            }
        }
        return keys;
    }

    /** 校验必填字段（含敏感字段）存在且非空。 */
    public static void validateRequired(String authType, Map<String, Object> config) {
        AuthTypeDef def = require(authType);
        for (FieldDef f : def.fields()) {
            Object v = config.get(f.key());
            boolean missing = v == null
                    || (v instanceof String s && s.trim().isEmpty())
                    || (v instanceof Map<?, ?> m && m.isEmpty());
            if (f.required() && missing) {
                throw BizException.badRequest("凭证字段缺失：" + f.label() + "（" + f.key() + "）");
            }
            if ("headers".equals(f.type()) && v != null && !(v instanceof Map<?, ?>)) {
                throw BizException.badRequest("凭证字段 headers 必须是键值对象");
            }
        }
    }

    /** 运行时解密全部敏感字段（仅内存使用，禁止回传/记录日志）。 */
    public static Map<String, Object> decrypt(String authType, Map<String, Object> stored, CredentialCipher cipher) {
        Map<String, Object> out = new LinkedHashMap<>(stored);
        AuthTypeDef def = require(authType);
        for (FieldDef f : def.fields()) {
            Object v = out.get(f.key());
            if (!f.secret() || v == null) {
                continue;
            }
            if ("headers".equals(f.type()) && v instanceof Map<?, ?> map) {
                Map<String, Object> headers = new LinkedHashMap<>();
                map.forEach((k, val) -> {
                    String text = val == null ? null : String.valueOf(val);
                    headers.put(String.valueOf(k), text != null && cipher.isEncrypted(text) ? cipher.decrypt(text) : text);
                });
                out.put(f.key(), headers);
            } else if (v instanceof String s && cipher.isEncrypted(s)) {
                out.put(f.key(), cipher.decrypt(s));
            }
        }
        return out;
    }

    /**
     * 合并并加密提交的凭证配置：
     * 敏感字段传 ****** 表示沿用旧密文（含 headers 中对应键），其余明文加密；非敏感字段明文保存。
     */
    public static Map<String, Object> mergeAndEncrypt(String authType, Map<String, Object> incoming,
                                                      Map<String, Object> existingEncrypted, CredentialCipher cipher) {
        AuthTypeDef def = require(authType);
        Map<String, Object> merged = new LinkedHashMap<>();
        Map<String, Object> existing = existingEncrypted == null ? Map.of() : existingEncrypted;
        for (FieldDef f : def.fields()) {
            Object v = incoming.get(f.key());
            if (v == null) {
                continue;
            }
            if (!f.secret()) {
                merged.put(f.key(), v);
                continue;
            }
            if ("headers".equals(f.type())) {
                if (!(v instanceof Map<?, ?> map)) {
                    throw BizException.badRequest("凭证字段 headers 必须是键值对象");
                }
                Map<String, Object> oldHeaders = existing.get(f.key()) instanceof Map<?, ?> old ? copyMap(old) : Map.of();
                Map<String, Object> headers = new LinkedHashMap<>();
                map.forEach((k, val) -> {
                    String key = String.valueOf(k);
                    String text = val == null ? null : String.valueOf(val);
                    if (text == null || text.isEmpty()) {
                        return;
                    }
                    if (MASK.equals(text)) {
                        Object old = oldHeaders.get(key);
                        if (old != null) {
                            headers.put(key, String.valueOf(old));
                        }
                        return;
                    }
                    headers.put(key, cipher.isEncrypted(text) ? text : cipher.encrypt(text));
                });
                merged.put(f.key(), headers);
            } else {
                String text = String.valueOf(v);
                if (text.isEmpty()) {
                    // 留空不写：编辑时表示保持旧值
                    Object old = existing.get(f.key());
                    if (old != null) {
                        merged.put(f.key(), old);
                    }
                    continue;
                }
                if (MASK.equals(text)) {
                    Object old = existing.get(f.key());
                    if (old == null) {
                        throw BizException.badRequest("凭证敏感字段不能仅为掩码，请填写真实值：" + f.label());
                    }
                    merged.put(f.key(), old);
                } else {
                    merged.put(f.key(), cipher.isEncrypted(text) ? text : cipher.encrypt(text));
                }
            }
        }
        // 保留非声明字段（历史/扩展字段），敏感键同样加密
        incoming.forEach((k, v) -> {
            if (!merged.containsKey(k) && v != null) {
                boolean secretKey = fSecretKey(k);
                merged.put(k, secretKey && v instanceof String s && !s.isEmpty() && !MASK.equals(s)
                        ? (cipher.isEncrypted(s) ? s : cipher.encrypt(s)) : v);
            }
        });
        return merged;
    }

    private static boolean fSecretKey(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        return lower.contains("password") || lower.contains("secret") || lower.contains("token")
                || lower.contains("apikey") || lower.contains("api_key");
    }

    private static Map<String, Object> copyMap(Map<?, ?> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    /** 生成回显视图：敏感字段统一掩码（headers 保留键名、值掩码）。 */
    public static Map<String, Object> maskConfig(String authType, Map<String, Object> stored,
                                                 ObjectMapper objectMapper) {
        Map<String, Object> out = new LinkedHashMap<>();
        AuthTypeDef def = require(authType);
        for (FieldDef f : def.fields()) {
            Object v = stored.get(f.key());
            if (v == null) {
                continue;
            }
            if (!f.secret()) {
                out.put(f.key(), v);
            } else if ("headers".equals(f.type()) && v instanceof Map<?, ?> map) {
                Map<String, Object> headers = new LinkedHashMap<>();
                map.forEach((k, val) -> headers.put(String.valueOf(k), MASK));
                out.put(f.key(), headers);
            } else {
                out.put(f.key(), MASK);
            }
        }
        return out;
    }

    /** 摘要账号：列表/选择器展示用，不暴露敏感信息。 */
    public static String maskedAccount(String authType, Map<String, Object> stored) {
        String type = normalize(authType);
        return switch (type) {
            case "DB_PASSWORD", "BASIC" -> valueOf(stored.get("username"), "账号已配置");
            case "API_KEY" -> {
                String in = valueOf(stored.get("in"), "header");
                String name = valueOf(stored.get("name"), "");
                yield name.isEmpty() ? "API Key（" + in + "）" : in + ":" + name;
            }
            case "AK_SK" -> valueOf(stored.get("accessKeyId"), "AK 已配置");
            case "SERVICE_TOKEN" -> valueOf(stored.get("headerName"), "请求头令牌");
            case "CUSTOM_HEADERS" -> {
                Object headers = stored.get("headers");
                int size = headers instanceof Map<?, ?> m ? m.size() : 0;
                yield size + " 个请求头";
            }
            case "BEARER" -> "Bearer Token 已配置";
            case "OAUTH2" -> valueOf(stored.get("clientId"), "OAuth2 客户端");
            default -> "-";
        };
    }

    private static String valueOf(Object v, String fallback) {
        if (v == null) {
            return fallback;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? fallback : s;
    }

    /** 解析 JSON 对象（失败返回空 Map）。 */
    public static Map<String, Object> parse(ObjectMapper om, String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return om.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }
}
