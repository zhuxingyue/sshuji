package com.company.sdp.integration.datasource;

import com.company.sdp.common.BizException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 数据源类型注册表（source-type-registry）：以类型描述统一声明连接/凭证/采集参数/变量与能力，
 * 驱动后端校验、AI schema 与前端表单（connectionSchema / credentialSchema / bindingSchema）。
 */
@Component
public class SourceTypeRegistry {

    public record SchemaField(String key, String label, String widget, boolean required,
                              String placeholder, String defaultValue) {
    }

    public record VariableDef(String name, String label, String type, boolean required,
                              String defaultValue, List<String> options) {
    }

    public record SourceTypeDef(String type, String label, String description,
                                List<SchemaField> connectionSchema,
                                List<SchemaField> bindingSchema,
                                List<String> credentialAuthTypes,
                                List<String> connectionKeys,
                                List<String> bindingKeys,
                                List<VariableDef> variables,
                                List<String> capabilities,
                                boolean robotsApplicable) {
        /** 前端/接口返回的凭证声明块。 */
        public Map<String, Object> credentialSchema() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("authTypes", credentialAuthTypes);
            return m;
        }
    }

    private static SchemaField f(String key, String label, String widget, boolean required, String placeholder, String defaultValue) {
        return new SchemaField(key, label, widget, required, placeholder, defaultValue);
    }

    private static final List<SourceTypeDef> DEFS = List.of(
            new SourceTypeDef("DB", "数据库", "JDBC 只读连接，按绑定 SQL 采集", List.of(
                    f("url", "JDBC 地址", "text", true, "jdbc:mysql://host:3306/db", null)),
                    List.of(
                            f("sql", "采集 SQL", "textarea", false, "SELECT ...", null),
                            f("table", "表名", "text", false, "orders", null),
                            f("columns", "列", "text", false, "id,name", null),
                            f("where", "条件", "text", false, "updated_at > ...", null),
                            f("probeSql", "探活 SQL", "text", false, "SELECT 1", "SELECT 1"),
                            f("watermarkField", "水位字段", "text", false, "updated_at", null),
                            f("maxRows", "最大行数", "number", false, "500", "500")),
                    List.of("DB_PASSWORD", "NONE"),
                    List.of("url", "jdbcUrl", "driver"),
                    List.of("sql", "table", "columns", "where", "probeSql", "watermarkField", "maxRows"),
                    List.of(),
                    List.of("probe", "sample", "fetch", "watermark"),
                    false),
            new SourceTypeDef("FILE", "文件", "读取本地目录下 CSV / TSV / TXT 文件", List.of(
                    f("rootPath", "根目录地址", "text", true, "/data/import/shop", null),
                    f("path", "目录地址（兼容旧配置）", "text", false, "/data/import/shop", null),
                    f("allowSubdir", "允许子目录", "switch", false, null, "true")),
                    List.of(
                            f("path", "相对路径", "text", false, "2026-01/" , null),
                            f("delimiter", "分隔符", "text", false, "自动（CSV=, TSV=TAB）", null),
                            f("encoding", "编码", "select", false, "UTF-8", "UTF-8"),
                            f("hasHeader", "首行为表头", "switch", false, null, "true")),
                    List.of("NONE"),
                    List.of("path", "rootPath", "allowSubdir"),
                    List.of("path", "delimiter", "encoding", "hasHeader"),
                    List.of(),
                    List.of("probe", "sample", "fetch"),
                    false),
            new SourceTypeDef("API", "接口", "HTTP 接口 + listPath 解析结构化列表", List.of(
                    f("baseUrl", "接口基地址", "text", false, "https://api.example.com", null)),
                    List.of(
                            f("url", "请求路径/地址", "text", true, "/v1/orders", null),
                            f("method", "请求方法", "select", false, "GET", "GET"),
                            f("headers", "非敏感请求头", "json", false, "{}", null),
                            f("body", "请求体", "textarea", false, null, null),
                            f("listPath", "列表路径", "text", false, "data.list", null),
                            f("queryParams", "查询参数", "json", false, "{}", null),
                            f("maxRows", "最大行数", "number", false, "500", "500")),
                    List.of("NONE", "BASIC", "BEARER", "API_KEY", "CUSTOM_HEADERS", "AK_SK"),
                    List.of("baseUrl"),
                    List.of("url", "method", "headers", "body", "listPath", "queryParams", "params", "maxRows"),
                    List.of(),
                    List.of("probe", "sample", "fetch", "robots"),
                    true),
            new SourceTypeDef("SERVICE", "数据服务", "对接采集执行服务，触发采集后按结果表增量读取", List.of(
                    f("baseUrl", "采集服务地址", "text", true, "http://127.0.0.1:5600", null)),
                    List.of(
                            f("platform", "采集平台", "text", false, "platform", null),
                            f("endpoint", "采集接口", "text", true, "/api/collect/...", null),
                            f("statusPath", "状态接口", "text", false, null, null),
                            f("resultTables", "结果表", "json", false, "[]", null),
                            f("incrementalColumn", "增量字段", "text", false, "id", null),
                            f("params", "采集参数", "json", false, "{}", null),
                            f("waitTimeoutSeconds", "等待超时(s)", "number", false, "1800", "1800"),
                            f("pollIntervalSeconds", "轮询间隔(s)", "number", false, "3", "3")),
                    List.of("NONE", "SERVICE_TOKEN", "CUSTOM_HEADERS", "BASIC", "BEARER"),
                    List.of("baseUrl"),
                    List.of("platform", "platformName", "endpoint", "statusPath", "params", "resultTable",
                            "resultTables", "incrementalColumn", "waitTimeoutSeconds", "pollIntervalSeconds"),
                    List.of(),
                    List.of("probe", "sample", "fetch", "timeline"),
                    false),
            new SourceTypeDef("AI_SCRIPT", "自动化脚本（AI）", "在受控沙箱中执行已审批生效的脚本", List.of(
                    f("sandboxBaseUrl", "沙箱/运行时地址（可选）", "text", false, null, null)),
                    List.of(
                            f("scriptId", "脚本 ID", "text", false, "SCR_xxx", null),
                            f("version", "脚本版本", "number", false, null, null),
                            f("params", "脚本参数", "json", false, "{}", null),
                            f("maxRows", "最大行数", "number", false, "500", "500"),
                            f("timeoutMs", "超时（毫秒）", "number", false, "30000", "30000")),
                    List.of("NONE", "SERVICE_TOKEN"),
                    List.of("sandboxBaseUrl"),
                    List.of("scriptId", "version", "scriptKey", "params", "maxRows", "timeoutMs"),
                    List.of(),
                    List.of("probe", "fetch", "sandbox", "result-envelope"),
                    false)
    );

    private final Map<String, SourceTypeDef> index = new LinkedHashMap<>();

    public SourceTypeRegistry() {
        for (SourceTypeDef def : DEFS) {
            index.put(def.type(), def);
        }
    }

    public List<SourceTypeDef> all() {
        return DEFS;
    }

    public boolean supports(String type) {
        return type != null && index.containsKey(type.trim().toUpperCase(Locale.ROOT));
    }

    public SourceTypeDef require(String type) {
        if (type == null) {
            throw BizException.badRequest("数据源类型不能为空");
        }
        SourceTypeDef def = index.get(type.trim().toUpperCase(Locale.ROOT));
        if (def == null) {
            throw BizException.badRequest("暂不支持的数据源类型：" + type);
        }
        return def;
    }

    public SourceTypeDef find(String type) {
        return type == null ? null : index.get(type.trim().toUpperCase(Locale.ROOT));
    }

    public List<String> bindingKeys(String type) {
        SourceTypeDef def = find(type);
        return def == null ? List.of() : def.bindingKeys();
    }

    public List<String> credentialAuthTypes(String type) {
        SourceTypeDef def = find(type);
        return def == null ? List.of("NONE") : def.credentialAuthTypes();
    }

    /**
     * 校验采集参数覆盖（default_config / 绑定参数）：仅允许类型 bindingKeys 内的键，
     * 连接与凭证键一律拒绝。
     */
    public void validateBindingConfig(String type, Map<String, Object> config) {
        if (config == null || config.isEmpty()) {
            return;
        }
        List<String> allowed = bindingKeys(type);
        List<String> unknown = new ArrayList<>();
        for (String key : config.keySet()) {
            if (key == null || key.startsWith("__")) {
                continue;
            }
            // variables：绑定层业务变量值（param-variables），结构由 ParamTemplateResolver 校验
            if ("variables".equals(key)) {
                continue;
            }
            if (!allowed.contains(key)) {
                unknown.add(key);
            }
        }
        if (!unknown.isEmpty()) {
            throw BizException.badRequest("采集参数仅支持以下键：" + String.join("/", allowed)
                    + "，不支持：" + String.join("/", unknown));
        }
    }

    /** 类型接口视图（附加 credentialSchema 块，便于前端/AI 直接消费）。 */
    public Map<String, Object> toView(SourceTypeDef def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", def.type());
        m.put("label", def.label());
        m.put("description", def.description());
        m.put("connectionSchema", def.connectionSchema());
        m.put("credentialSchema", def.credentialSchema());
        m.put("bindingSchema", def.bindingSchema());
        m.put("bindingKeys", def.bindingKeys());
        m.put("connectionKeys", def.connectionKeys());
        m.put("variables", def.variables());
        m.put("capabilities", def.capabilities());
        m.put("robotsApplicable", def.robotsApplicable());
        return m;
    }
}
