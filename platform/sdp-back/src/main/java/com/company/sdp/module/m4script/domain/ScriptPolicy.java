package com.company.sdp.module.m4script.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 脚本安全策略常量（M4.1）：与 sandbox-service 的 policy.mjs 保持同一口径，
 * 平台侧预检查 + 审批门禁 + 沙箱提交时二次校验，任一处拒绝即阻断。
 */
public final class ScriptPolicy {

    public static final String RUNTIME_PYTHON = "python";
    public static final String RUNTIME_NODE = "node";

    private static final Map<String, Set<String>> DEPENDENCY_WHITELIST = new LinkedHashMap<>();

    static {
        DEPENDENCY_WHITELIST.put(RUNTIME_PYTHON, Set.of(
                "requests", "urllib3", "pandas", "numpy", "pyyaml", "dateutil", "python-dateutil",
                "beautifulsoup4", "bs4", "lxml", "openpyxl", "pytz", "simplejson"));
        DEPENDENCY_WHITELIST.put(RUNTIME_NODE, Set.of(
                "axios", "lodash", "dayjs", "cheerio", "csv-parse", "jsonpath", "node-fetch", "uuid"));
    }

    private ScriptPolicy() {
    }

    /** 脚本 language（custom_script.language）与沙箱 runtime 的映射。 */
    public static String runtimeOfLanguage(String language) {
        String lang = language == null ? "" : language.trim().toLowerCase();
        if ("javascript".equals(lang) || "js".equals(lang) || "node".equals(lang)) {
            return RUNTIME_NODE;
        }
        return RUNTIME_PYTHON;
    }

    public static String languageOfRuntime(String runtime) {
        return RUNTIME_NODE.equalsIgnoreCase(runtime == null ? "" : runtime.trim()) ? "javascript" : "python";
    }

    public static boolean supportsRuntime(String runtime) {
        return DEPENDENCY_WHITELIST.containsKey(runtime == null ? "" : runtime.trim().toLowerCase());
    }

    public static Set<String> allowedDependencies(String runtime) {
        return DEPENDENCY_WHITELIST.getOrDefault(runtime == null ? "" : runtime.trim().toLowerCase(), Set.of());
    }

    public static Map<String, List<String>> dependencyWhitelist() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        DEPENDENCY_WHITELIST.forEach((k, v) -> out.put(k, List.copyOf(new TreeSet<>(v))));
        return out;
    }

    /** 依赖声明归一化为包名（去掉版本约束/扩展标记）。 */
    public static String dependencyName(String dep) {
        if (dep == null) {
            return "";
        }
        return dep.trim().split("[<>=!~\\[\\s]")[0].toLowerCase();
    }
}
