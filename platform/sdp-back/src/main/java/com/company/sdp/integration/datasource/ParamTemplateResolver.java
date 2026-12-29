package com.company.sdp.integration.datasource;

import com.company.sdp.common.BizException;
import com.company.sdp.module.m2source.infrastructure.SourceConfigCodec;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 迭代五 M4.5 批次二：参数变量与模板解析（param-variables）。
 * <ul>
 *   <li>模板语法：${var} / ${var:default}，解析时机为每次执行前，持久化只保存模板与变量值</li>
 *   <li>系统变量：now/today/watermark/lastSuccessTime/batchNo/maxRows/page/cursor</li>
 *   <li>业务变量：类型注册表 variables + 数据源 default_config.variables 定义，绑定 source_config.variables 填值</li>
 *   <li>注入防护：DB 参数化为 PreparedStatement ?（标识符白名单）、HTTP query/body 编码、
 *       path 变量拒绝 / 与 ..、解析失败/必填缺失直接报错不降级</li>
 * </ul>
 */
@Component
public class ParamTemplateResolver {

    public static final Set<String> SYSTEM_VARS = Set.of(
            "now", "today", "watermark", "lastSuccessTime", "batchNo", "maxRows", "page", "cursor");

    /** 禁止作为业务变量名/模板引用：连接定位键、凭证字段键与敏感头（禁止 ${credential.xxx} 等凭证引用）。 */
    public static final Set<String> FORBIDDEN_VARS = Set.of(
            "url", "jdbcurl", "driver", "baseurl", "rootpath", "allowsubdir", "sandboxbaseurl",
            "username", "password", "token", "secret", "secretkey", "apikey", "api_key",
            "accesskey", "accesskeysecret", "credential", "credentialref", "authorization", "cookie",
            "headers", "connconfig", "defaultconfig", "credential.password", "credential.secret");

    private static final Pattern VAR_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]*)}");
    private static final Pattern SQL_QUOTED_PLACEHOLDER = Pattern.compile("'\\$\\{([^}]*)}'");
    private static final Pattern SQL_PLACEHOLDER = Pattern.compile("\\$\\{([^}]*)}");
    private static final Pattern TABLE_IDENT = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final Pattern COLUMNS_IDENT = Pattern.compile("^[A-Za-z0-9_]+(\\s*,\\s*[A-Za-z0-9_]+)*$");
    private static final DateTimeFormatter NOW_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public record VariableDef(String name, String label, String type, boolean required,
                              String defaultValue, List<String> options) {
    }

    /** 解析变量定义：支持 [{name,label,type,required,default,options}] 或 {name: value|{...}}。 */
    public List<VariableDef> parseDefs(Object raw) {
        List<VariableDef> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    String name = text(m.get("name"));
                    if (!StringUtils.hasText(name)) {
                        continue;
                    }
                    String label = text(m.get("label"));
                    String type = text(m.get("type"));
                    boolean required = bool(m.get("required"));
                    String def = firstText(m.get("default"), m.get("defaultValue"));
                    List<String> options = new ArrayList<>();
                    if (m.get("options") instanceof List<?> opts) {
                        for (Object o : opts) {
                            if (o != null) {
                                options.add(String.valueOf(o));
                            }
                        }
                    }
                    out.add(new VariableDef(name.trim(), StringUtils.hasText(label) ? label : name.trim(),
                            StringUtils.hasText(type) ? type : "string", required, def, options));
                } else if (item instanceof String s && StringUtils.hasText(s)) {
                    out.add(new VariableDef(s.trim(), s.trim(), "string", false, null, List.of()));
                }
            }
            return out;
        }
        if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String name = e.getKey() == null ? null : String.valueOf(e.getKey()).trim();
                if (!StringUtils.hasText(name)) {
                    continue;
                }
                Object v = e.getValue();
                if (v instanceof Map<?, ?> m) {
                    String label = text(m.get("label"));
                    String type = text(m.get("type"));
                    boolean required = bool(m.get("required"));
                    String def = firstText(m.get("default"), m.get("defaultValue"));
                    List<String> options = new ArrayList<>();
                    if (m.get("options") instanceof List<?> opts) {
                        for (Object o : opts) {
                            if (o != null) {
                                options.add(String.valueOf(o));
                            }
                        }
                    }
                    out.add(new VariableDef(name, StringUtils.hasText(label) ? label : name,
                            StringUtils.hasText(type) ? type : "string", required, def, options));
                } else {
                    out.add(new VariableDef(name, name, "string", false, v == null ? null : String.valueOf(v), List.of()));
                }
            }
        }
        return out;
    }

    /** 类型注册表变量 + 默认配置变量合并（同名以数据源默认配置为准）。 */
    public List<VariableDef> mergeDefs(List<SourceTypeRegistry.VariableDef> typeVars, Object defaultConfigVariables) {
        Map<String, VariableDef> merged = new LinkedHashMap<>();
        if (typeVars != null) {
            for (SourceTypeRegistry.VariableDef v : typeVars) {
                if (v != null && StringUtils.hasText(v.name())) {
                    merged.put(v.name(), new VariableDef(v.name(), StringUtils.hasText(v.label()) ? v.label() : v.name(),
                            StringUtils.hasText(v.type()) ? v.type() : "string", v.required(), v.defaultValue(),
                            v.options() == null ? List.of() : v.options()));
                }
            }
        }
        for (VariableDef v : parseDefs(defaultConfigVariables)) {
            merged.put(v.name(), v);
        }
        return new ArrayList<>(merged.values());
    }

    /** 解析变量值：支持 Map<name,value> 或 [{name,value}]。 */
    public Map<String, Object> parseValues(Object raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw == null) {
            return out;
        }
        if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                String name = String.valueOf(e.getKey()).trim();
                if (!name.isEmpty()) {
                    out.put(name, e.getValue());
                }
            }
            return out;
        }
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m && m.get("name") != null) {
                    out.put(String.valueOf(m.get("name")).trim(), m.get("value"));
                }
            }
        }
        return out;
    }

    /** 校验变量定义：命名合法、不得与系统变量/连接凭证键冲突、不得重复。 */
    public void validateDefs(List<VariableDef> defs) {
        if (defs == null) {
            return;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (VariableDef def : defs) {
            validateName(def.name());
            if (!seen.add(def.name())) {
                throw BizException.badRequest("变量定义重复：" + def.name());
            }
        }
    }

    /** 校验业务变量名（定义/取值）：禁止系统变量、连接/凭证键与非法字符。 */
    public void validateName(String name) {
        if (!StringUtils.hasText(name) || !VAR_NAME.matcher(name.trim()).matches()) {
            throw BizException.badRequest("变量名不合法（仅字母/数字/下划线且不以数字开头）：" + name);
        }
        String n = name.trim();
        if (SYSTEM_VARS.contains(n)) {
            throw BizException.badRequest("变量名与系统变量冲突：" + n);
        }
        validateTemplateVar(n);
    }

    /** 校验模板占位符引用名：允许系统变量（now/today/watermark/batchNo/page 等），禁止连接/凭证键与非法字符。 */
    private void validateTemplateVar(String name) {
        if (!StringUtils.hasText(name) || !VAR_NAME.matcher(name.trim()).matches()) {
            throw BizException.badRequest("变量名不合法（仅字母/数字/下划线且不以数字开头）：" + name);
        }
        String n = name.trim();
        String lower = n.toLowerCase(Locale.ROOT);
        if (FORBIDDEN_VARS.contains(lower) || lower.startsWith("credential") || n.startsWith("__")) {
            throw BizException.badRequest("变量名禁止与连接/凭证键冲突：" + n);
        }
    }

    /** 校验绑定变量值：只能填写已定义变量，必填变量必须有值或默认值。 */
    public void validateValues(List<VariableDef> defs, Object rawValues) {
        List<VariableDef> safeDefs = defs == null ? List.of() : defs;
        validateDefs(safeDefs);
        Map<String, VariableDef> defMap = new LinkedHashMap<>();
        for (VariableDef d : safeDefs) {
            defMap.put(d.name(), d);
        }
        Map<String, Object> values = parseValues(rawValues);
        for (String name : values.keySet()) {
            validateName(name);
            if (!defMap.containsKey(name)) {
                throw BizException.badRequest("未定义的变量：" + name);
            }
        }
        for (VariableDef d : safeDefs) {
            if (!d.required()) {
                continue;
            }
            Object v = values.get(d.name());
            if ((v == null || !StringUtils.hasText(String.valueOf(v))) && !StringUtils.hasText(d.defaultValue())) {
                throw BizException.badRequest("缺少必填变量：" + d.name()
                        + (StringUtils.hasText(d.label()) && !d.label().equals(d.name()) ? "（" + d.label() + "）" : ""));
            }
        }
    }

    /** 合并默认值与绑定值，返回变量名 -> 字符串值。 */
    public Map<String, String> resolveVariableValues(List<VariableDef> defs, Object rawValues) {
        List<VariableDef> safeDefs = defs == null ? List.of() : defs;
        validateValues(safeDefs, rawValues);
        Map<String, String> resolved = new LinkedHashMap<>();
        for (VariableDef d : safeDefs) {
            if (StringUtils.hasText(d.defaultValue())) {
                resolved.put(d.name(), d.defaultValue());
            }
        }
        Map<String, Object> values = parseValues(rawValues);
        for (Map.Entry<String, Object> e : values.entrySet()) {
            if (e.getValue() != null && StringUtils.hasText(String.valueOf(e.getValue()))) {
                resolved.put(e.getKey(), String.valueOf(e.getValue()));
            }
        }
        for (VariableDef d : safeDefs) {
            if (d.required() && !resolved.containsKey(d.name())) {
                throw BizException.badRequest("缺少必填变量：" + d.name());
            }
        }
        return resolved;
    }

    /** 执行期系统变量注入。 */
    public Map<String, String> systemVars(String watermark, String lastSuccessTime, String batchNo,
                                          Integer maxRows, Integer page, String cursor) {
        LocalDateTime now = LocalDateTime.now();
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("now", now.format(NOW_FMT));
        vars.put("today", now.toLocalDate().toString());
        vars.put("watermark", watermark == null ? "" : watermark);
        vars.put("lastSuccessTime", lastSuccessTime == null ? "" : lastSuccessTime);
        vars.put("batchNo", batchNo == null ? "" : batchNo);
        vars.put("maxRows", maxRows == null ? "" : String.valueOf(maxRows));
        vars.put("page", page == null ? "1" : String.valueOf(page));
        vars.put("cursor", cursor == null ? "" : cursor);
        return vars;
    }

    /** 普通字符串模板解析：${var} / ${var:default}，失败不降级直接报错。 */
    public String resolve(String template, Map<String, String> vars) {
        if (template == null) {
            return null;
        }
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(template, last, m.start());
            sb.append(resolveContent(m.group(1), vars));
            last = m.end();
        }
        sb.append(template.substring(last));
        String out = sb.toString();
        if (out.contains("${")) {
            throw BizException.badRequest("模板变量解析失败，存在未闭合或不支持的占位符");
        }
        return out;
    }

    private String resolveContent(String content, Map<String, String> vars) {
        String raw = content == null ? "" : content.trim();
        int colon = raw.indexOf(':');
        String name = colon >= 0 ? raw.substring(0, colon).trim() : raw;
        String def = colon >= 0 ? raw.substring(colon + 1) : null;
        validateTemplateVar(name);
        if (vars != null && vars.containsKey(name)) {
            String v = vars.get(name);
            return v == null ? "" : v;
        }
        if (def != null) {
            return def;
        }
        throw BizException.badRequest("变量未定义或缺少值：" + name);
    }

    /**
     * 解析执行配置：按源类型做注入防护并返回适配器可读配置（每次执行前基于原始配置副本调用）。
     */
    public Map<String, Object> resolveConfig(String sourceType, Map<String, Object> rawConfig,
                                             Map<String, String> businessVars, Map<String, String> systemVars) {
        Map<String, Object> out = rawConfig == null ? new LinkedHashMap<>() : new LinkedHashMap<>(rawConfig);
        out.remove("variables");
        scanForbidden(out);
        Map<String, String> vars = new LinkedHashMap<>();
        if (businessVars != null) {
            vars.putAll(businessVars);
        }
        if (systemVars != null) {
            vars.putAll(systemVars);
        }
        String type = sourceType == null ? "" : sourceType.toUpperCase(Locale.ROOT);
        switch (type) {
            case "DB" -> resolveDb(out, vars);
            case "FILE" -> {
                if (out.get("path") instanceof String s && StringUtils.hasText(s)) {
                    out.put("path", resolvePathTemplate(s, vars, "path"));
                }
                resolvePlainKeys(out, vars, Set.of("path"));
            }
            case "API" -> resolveApi(out, vars);
            case "SERVICE" -> {
                for (String key : List.of("endpoint", "statusPath")) {
                    if (out.get(key) instanceof String s && StringUtils.hasText(s)) {
                        out.put(key, resolvePathTemplate(s, vars, key));
                    }
                }
                resolvePlainKeys(out, vars, Set.of("endpoint", "statusPath", "url", "body"));
                if (out.get("url") instanceof String s && StringUtils.hasText(s)) {
                    out.put("url", resolvePathTemplate(s, vars, "url"));
                }
                if (out.get("body") instanceof String s && StringUtils.hasText(s)) {
                    out.put("body", resolveJsonEscaped(s, vars));
                }
            }
            default -> resolvePlainMap(out, vars);
        }
        return out;
    }

    private void resolveDb(Map<String, Object> cfg, Map<String, String> vars) {
        List<Object> sqlParams = new ArrayList<>();
        if (cfg.get("sql") instanceof String s && StringUtils.hasText(s)) {
            cfg.put("sql", parameterizeSql(s, vars, sqlParams));
            // sql 存在时 where 不参与执行，仅做变量合法性校验
            if (cfg.get("where") instanceof String w && StringUtils.hasText(w)) {
                resolve(w, vars);
            }
        } else if (cfg.get("where") instanceof String w && StringUtils.hasText(w)) {
            cfg.put("where", parameterizeSql(w, vars, sqlParams));
            cfg.remove("sql");
        }
        if (!sqlParams.isEmpty()) {
            cfg.put("__sdp_sql_params", sqlParams);
        }
        List<Object> probeParams = new ArrayList<>();
        if (cfg.get("probeSql") instanceof String ps && StringUtils.hasText(ps)) {
            cfg.put("probeSql", parameterizeSql(ps, vars, probeParams));
        }
        if (!probeParams.isEmpty()) {
            cfg.put("__sdp_probe_params", probeParams);
        }
        for (String key : List.of("table", "columns")) {
            if (cfg.get(key) instanceof String s && StringUtils.hasText(s)) {
                String resolved = resolveIdentifier(s, vars, "columns".equals(key) ? COLUMNS_IDENT : TABLE_IDENT, key);
                cfg.put(key, resolved);
            }
        }
        resolvePlainKeys(cfg, vars, Set.of("sql", "where", "probeSql", "table", "columns"));
    }

    private void resolveApi(Map<String, Object> cfg, Map<String, String> vars) {
        if (cfg.get("url") instanceof String s && StringUtils.hasText(s)) {
            cfg.put("url", resolvePathTemplate(s, vars, "url"));
        }
        if (cfg.get("body") instanceof String s && StringUtils.hasText(s)) {
            cfg.put("body", resolveJsonEscaped(s, vars));
        }
        Object headers = cfg.get("headers");
        if (headers instanceof Map<?, ?> hm) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            hm.forEach((k, v) -> {
                String name = String.valueOf(k);
                if (SourceConfigCodec.isSensitiveHeader(name)) {
                    resolved.put(name, v);
                } else if (v instanceof String sv) {
                    resolved.put(name, resolve(sv, vars));
                } else {
                    resolved.put(name, v);
                }
            });
            cfg.put("headers", resolved);
        }
        resolvePlainKeys(cfg, vars, Set.of("url", "body", "headers"));
    }

    private void resolvePlainMap(Map<String, Object> cfg, Map<String, String> vars) {
        resolvePlainKeys(cfg, vars, Set.of());
    }

    private void resolvePlainKeys(Map<String, Object> cfg, Map<String, String> vars, Set<String> skip) {
        for (Map.Entry<String, Object> e : new ArrayList<>(cfg.entrySet())) {
            if (skip.contains(e.getKey()) || e.getKey().startsWith("__sdp_")) {
                continue;
            }
            e.setValue(resolveRecursive(e.getValue(), vars));
        }
    }

    private Object resolveRecursive(Object value, Map<String, String> vars) {
        if (value instanceof String s) {
            return s.contains("${") ? resolve(s, vars) : s;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), resolveRecursive(v, vars)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            for (Object item : list) {
                out.add(resolveRecursive(item, vars));
            }
            return out;
        }
        return value;
    }

    /** SQL 模板参数化：'${var}' 或 ${var} 统一替换为 ?，值按顺序进入参数列表（防 SQL 注入）。 */
    private String parameterizeSql(String sql, Map<String, String> vars, List<Object> params) {
        String step1 = replaceSql(sql, SQL_QUOTED_PLACEHOLDER, vars, params);
        return replaceSql(step1, SQL_PLACEHOLDER, vars, params);
    }

    private String replaceSql(String text, Pattern pattern, Map<String, String> vars, List<Object> params) {
        Matcher m = pattern.matcher(text);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(text, last, m.start());
            sb.append('?');
            params.add(resolveContent(m.group(1), vars));
            last = m.end();
        }
        sb.append(text.substring(last));
        String out = sb.toString();
        if (out.contains("${")) {
            throw BizException.badRequest("SQL 模板变量解析失败，存在不支持的占位符");
        }
        return out;
    }

    /** 标识符模板（表名/列名）：变量值必须匹配白名单字符，解析结果再做一次白名单校验。 */
    private String resolveIdentifier(String template, Map<String, String> vars, Pattern allowed, String field) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(template, last, m.start());
            String val = resolveContent(m.group(1), vars);
            if (!allowed.matcher(val.trim()).matches()) {
                throw BizException.badRequest("变量值不满足标识符白名单（仅字母/数字/下划线）：" + field);
            }
            sb.append(val.trim());
            last = m.end();
        }
        sb.append(template.substring(last));
        String out = sb.toString().trim();
        if (!allowed.matcher(out).matches()) {
            throw BizException.badRequest("标识符模板解析结果不合法：" + field);
        }
        return out;
    }

    /** 路径类模板（FILE path / API url / SERVICE endpoint 等）：变量值拒绝 / 与 ..，防止路径穿越。 */
    private String resolvePathTemplate(String template, Map<String, String> vars, String field) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(template, last, m.start());
            String val = resolveContent(m.group(1), vars);
            if (val.contains("..") || val.contains("/") || val.contains("\\")
                    || val.contains("?") || val.contains("#") || val.chars().anyMatch(Character::isISOControl)) {
                throw BizException.badRequest("变量值包含非法路径字符（禁止 / \\ .. ? #）：" + field);
            }
            sb.append(val);
            last = m.end();
        }
        sb.append(template.substring(last));
        String out = sb.toString();
        if (out.contains("..") || out.chars().anyMatch(c -> c < 0x20)) {
            throw BizException.badRequest("路径模板解析结果不合法（禁止 .. 与控制字符）：" + field);
        }
        return out;
    }

    /** HTTP body 模板：变量值做字符串转义（防引号/控制字符注入 JSON 或请求体）。 */
    private String resolveJsonEscaped(String template, Map<String, String> vars) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(template, last, m.start());
            String val = resolveContent(m.group(1), vars);
            sb.append(escapeValue(val));
            last = m.end();
        }
        sb.append(template.substring(last));
        String out = sb.toString();
        if (out.contains("${")) {
            throw BizException.badRequest("请求体模板变量解析失败，存在不支持的占位符");
        }
        return out;
    }

    private String escapeValue(String v) {
        StringBuilder sb = new StringBuilder(v.length() + 8);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    /** 全配置扫描：任何位置出现凭证/嵌套引用或未通过白名单的占位符即报错。 */
    private void scanForbidden(Object value) {
        if (value instanceof String s) {
            if (!s.contains("${")) {
                return;
            }
            Matcher m = PLACEHOLDER.matcher(s);
            while (m.find()) {
                String raw = m.group(1) == null ? "" : m.group(1).trim();
                int colon = raw.indexOf(':');
                String name = (colon >= 0 ? raw.substring(0, colon) : raw).trim();
                validateTemplateVar(name);
            }
        } else if (value instanceof Map<?, ?> map) {
            for (Object v : map.values()) {
                scanForbidden(v);
            }
        } else if (value instanceof List<?> list) {
            for (Object v : list) {
                scanForbidden(v);
            }
        }
    }

    private static String text(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String firstText(Object a, Object b) {
        String s = text(a);
        if (StringUtils.hasText(s)) {
            return s;
        }
        s = text(b);
        return StringUtils.hasText(s) ? s : null;
    }

    private static boolean bool(Object o) {
        if (o instanceof Boolean b) {
            return b;
        }
        return o != null && Boolean.parseBoolean(String.valueOf(o));
    }
}
