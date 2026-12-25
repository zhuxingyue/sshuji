package com.company.sdp.module.m4script.domain;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 脚本静态安全准入检查（M4.1）：工作台「安全检查 / 试运行 / 提交审批 / 审批通过」前置门禁。
 * 规则与 sandbox-service/src/policy.mjs 对齐：
 * 危险 API 与系统命令、动态执行、低级网络模块、硬编码凭据、路径穿越、
 * 内网/云元数据地址拦截、外网白名单、依赖白名单、结果输出提示。
 */
@Component
public class ScriptStaticChecker {

    public record Finding(String severity, String code, String message, int line, int col) {
    }

    public record CheckResult(boolean ok, String status, int errorCount, int warningCount, List<Finding> findings) {
    }

    private record Rule(String code, String message, Pattern pattern) {
    }

    private static Rule rule(String code, String message, String regex) {
        return new Rule(code, message, Pattern.compile(regex, Pattern.MULTILINE));
    }

    private static final Pattern PRIVATE_HOST = Pattern.compile(
            "^(localhost|127\\.|10\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|169\\.254\\.|0\\.0\\.0\\.0|::1|metadata\\.google\\.internal)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern URL = Pattern.compile("https?://([^\\s'\"`)\\]}]+)");
    private static final Pattern SECRET_LITERAL = Pattern.compile(
            "(password|passwd|secret|token|api[_-]?key|access[_-]?key|authorization)\\s*[:=]\\s*['\"][^'\"\\n]{4,}['\"]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----)");
    private static final Pattern TRAVERSAL = Pattern.compile("(^|['\"\\s])\\.\\./", Pattern.MULTILINE);
    private static final Pattern PY_PRINT = Pattern.compile("\\bprint\\s*\\(");
    private static final Pattern JS_CONSOLE = Pattern.compile("\\bconsole\\.log\\s*\\(");

    private static final List<Rule> PY_DANGEROUS = List.of(
            rule("PY-DANGER-001", "禁止调用系统命令/进程控制 API",
                    "\\bos\\.(system|popen|execv\\w*|execl\\w*|spawn\\w*|fork|kill)\\s*\\("),
            rule("PY-DANGER-002", "禁止使用 subprocess 执行子进程", "\\bsubprocess\\b"),
            rule("PY-DANGER-003", "禁止使用原生扩展/FFI", "\\b(ctypes|cffi)\\b"),
            rule("PY-DANGER-004", "禁止动态导入模块", "\\b__import__\\s*\\(|\\bimportlib\\b"),
            rule("PY-DANGER-005", "禁止反序列化不可信数据", "\\b(pickle|marshal|shelve)\\.loads?\\b"),
            rule("PY-DANGER-006", "禁止动态执行代码", "\\b(eval|exec|compile)\\s*\\("),
            rule("PY-DANGER-007", "禁止直接使用 socket，联网请使用白名单 HTTP 客户端",
                    "\\bsocket\\s*\\.\\s*(socket|create_connection)\\b|\\bimport\\s+socket\\b|\\bfrom\\s+socket\\s+import\\b"),
            rule("PY-DANGER-008", "禁止伪终端操作", "\\bpty\\.spawn\\b"),
            rule("PY-DANGER-009", "禁止删除目录", "\\bshutil\\.rmtree\\b"),
            rule("PY-DANGER-010", "禁止访问系统敏感路径",
                    "\\bopen\\s*\\(\\s*[\"']/(etc|proc|sys|dev|root)\\b")
    );

    private static final List<Rule> JS_DANGEROUS = List.of(
            rule("JS-DANGER-001", "禁止使用 child_process 执行子进程", "\\bchild_process\\b"),
            rule("JS-DANGER-002", "禁止调用 Node 内部绑定/原生扩展", "\\bprocess\\.(binding|dlopen)\\b"),
            rule("JS-DANGER-003", "禁止动态执行代码", "\\bnew\\s+Function\\s*\\(|\\beval\\s*\\("),
            rule("JS-DANGER-004", "禁止直接使用低级网络/进程模块",
                    "require\\s*\\(\\s*[\"'](vm|worker_threads|cluster|inspector|dgram|net|tls|http2|dns)[\"']\\s*\\)"),
            rule("JS-DANGER-005", "禁止删除文件/修改权限",
                    "\\bfs\\.(rm|rmdir|unlink|chmod|chown)\\w*\\s*\\(")
    );

    /**
     * 执行静态安全准入检查。
     *
     * @param runtime            python / node
     * @param script             脚本内容
     * @param dependencyManifest 依赖清单（需命中白名单）
     * @param networkWhitelist   外网白名单（声明了外网地址时必须命中）
     */
    public CheckResult check(String runtime, String script, List<String> dependencyManifest,
                             List<String> networkWhitelist) {
        String rt = runtime == null ? "" : runtime.trim().toLowerCase();
        String text = script == null ? "" : script;
        List<Finding> findings = new ArrayList<>();

        if (!ScriptPolicy.supportsRuntime(rt)) {
            findings.add(new Finding("error", "RT-001", "runtime 仅支持 python / node", 1, 1));
            return toResult(findings);
        }
        if (!StringUtils.hasText(text)) {
            findings.add(new Finding("error", "SCRIPT-001", "脚本内容不能为空", 1, 1));
        }

        Set<String> allowed = ScriptPolicy.allowedDependencies(rt);
        if (dependencyManifest != null) {
            for (String raw : dependencyManifest) {
                if (!StringUtils.hasText(raw)) {
                    continue;
                }
                String name = ScriptPolicy.dependencyName(raw);
                if (!allowed.contains(name)) {
                    findings.add(new Finding("error", "DEP-001", "依赖不在白名单内：" + raw.trim(), 1, 1));
                }
            }
        }

        for (Rule r : ScriptPolicy.RUNTIME_PYTHON.equals(rt) ? PY_DANGEROUS : JS_DANGEROUS) {
            scanRule(text, r, findings);
        }
        scanSingle(text, SECRET_LITERAL, "SEC-001", "禁止在脚本中硬编码凭据（请通过任务参数注入）", findings);
        scanSingle(text, SECRET_KEY, "SEC-002", "检测到疑似密钥/私钥字面量", findings);
        scanSingle(text, TRAVERSAL, "FS-001", "检测到相对路径穿越（../），请仅访问任务工作目录", findings);

        List<String> whitelist = new ArrayList<>();
        if (networkWhitelist != null) {
            for (String h : networkWhitelist) {
                if (StringUtils.hasText(h)) {
                    whitelist.add(h.trim().toLowerCase());
                }
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = URL.matcher(text);
        while (m.find()) {
            String host = extractHost(m.group(1)).toLowerCase();
            int pos = m.start();
            if (!StringUtils.hasText(host) || !seen.add(host + ":" + pos)) {
                continue;
            }
            int[] lc = lineColOf(text, pos);
            if (PRIVATE_HOST.matcher(host).find()) {
                findings.add(new Finding("error", "NET-002", "禁止访问内网或云元数据地址：" + host, lc[0], lc[1]));
                continue;
            }
            if (!whitelist.isEmpty() && !hostAllowed(host, whitelist)) {
                findings.add(new Finding("error", "NET-001", "外网地址未在网络白名单内：" + host, lc[0], lc[1]));
            } else if (whitelist.isEmpty()) {
                findings.add(new Finding("error", "NET-001", "声明了外网地址但任务未配置网络白名单：" + host, lc[0], lc[1]));
            }
        }

        boolean hasOutput = ScriptPolicy.RUNTIME_PYTHON.equals(rt)
                ? PY_PRINT.matcher(text).find()
                : JS_CONSOLE.matcher(text).find();
        if (!hasOutput) {
            findings.add(new Finding("warning", "OUT-001", "脚本未检测到结果输出（最后一行需输出 JSON 结果）", 1, 1));
        }
        return toResult(findings);
    }

    public static boolean hostAllowed(String host, List<String> whitelist) {
        String h = host == null ? "" : host.trim().toLowerCase().replaceAll("^\\[|\\]$", "");
        if (h.isEmpty()) {
            return false;
        }
        for (String raw : whitelist) {
            String item = raw == null ? "" : raw.trim().toLowerCase();
            if (item.isEmpty()) {
                continue;
            }
            if (item.equals(h)) {
                return true;
            }
            if (item.startsWith("*.") && h.endsWith(item.substring(1))) {
                return true;
            }
        }
        return false;
    }

    private void scanRule(String text, Rule r, List<Finding> findings) {
        Matcher m = r.pattern().matcher(text);
        while (m.find()) {
            int[] lc = lineColOf(text, m.start());
            findings.add(new Finding("error", r.code(), r.message(), lc[0], lc[1]));
            if (m.end() == m.start()) {
                m.region(m.start() + 1, text.length());
            }
        }
    }

    private void scanSingle(String text, Pattern pattern, String code, String message, List<Finding> findings) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            int[] lc = lineColOf(text, m.start());
            findings.add(new Finding("error", code, message, lc[0], lc[1]));
            if (m.end() == m.start()) {
                m.region(m.start() + 1, text.length());
            }
        }
    }

    private static String extractHost(String urlHostPort) {
        String raw = urlHostPort == null ? "" : urlHostPort.trim();
        String withoutAuth = raw.contains("@") ? raw.substring(raw.lastIndexOf('@') + 1) : raw;
        String host = withoutAuth.split("/")[0];
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end > 0 ? host.substring(1, end) : host;
        }
        return host.split(":")[0];
    }

    private static int[] lineColOf(String text, int index) {
        int line = 1;
        int lastBreak = -1;
        for (int i = 0; i < index && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lastBreak = i;
            }
        }
        return new int[]{line, index - lastBreak};
    }

    private static CheckResult toResult(List<Finding> findings) {
        long errors = findings.stream().filter(f -> "error".equals(f.severity())).count();
        long warnings = findings.stream().filter(f -> "warning".equals(f.severity())).count();
        String status = errors > 0 ? "FAIL" : (warnings > 0 ? "WARN" : "PASS");
        return new CheckResult(errors == 0, status, (int) errors, (int) warnings, findings);
    }
}
