package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.SourceAdapter;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 文件适配器：读取本地目录下的 CSV / TSV / TXT 分隔文本（兼容单个文件路径与 HTTP 文本）。
 * conn_config: {path 目录地址（或兼容旧 url）, delimiter, encoding, hasHeader}
 */
@Component
public class FileSourceAdapter implements SourceAdapter {

    private static final Set<String> SUPPORTED_EXT = Set.of("csv", "tsv", "txt");

    @Override
    public String type() {
        return "FILE";
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        long start = System.currentTimeMillis();
        try {
            String url = str(config.get("url"));
            String extra = "";
            if (!StringUtils.hasText(url)) {
                Path target = resolveTarget(config);
                if (!Files.exists(target)) {
                    throw new IllegalArgumentException("本地目录不存在：" + target);
                }
                if (Files.isDirectory(target)) {
                    List<Path> files = listDataFiles(target);
                    if (files.isEmpty()) {
                        throw new IllegalArgumentException("目录下未找到可读取的数据文件（支持 csv/tsv/txt）：" + target);
                    }
                    extra = "，目录下 " + files.size() + " 个数据文件";
                }
            }
            List<Map<String, Object>> rows = fetch(config, 1);
            return new ProbeResult(true, System.currentTimeMillis() - start, "可读取" + extra + "，样例行数 " + rows.size());
        } catch (Exception e) {
            return new ProbeResult(false, System.currentTimeMillis() - start, " 读取失败：" + e.getMessage());
        }
    }

    @Override
    public List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows) {
        if (maxRows <= 0) {
            return new ArrayList<>();
        }
        String url = str(config.get("url"));
        Charset charset = charsetOf(config);
        boolean hasHeader = !"false".equalsIgnoreCase(str(config.get("hasHeader")));
        try {
            if (StringUtils.hasText(url)) {
                String delimiter = delimiterFor(config, null);
                return parseLines(readUrl(url, charset), delimiter, hasHeader, maxRows);
            }
            Path target = resolveTarget(config);
            if (!Files.exists(target)) {
                throw new IllegalArgumentException("本地目录不存在：" + target);
            }
            if (Files.isDirectory(target)) {
                List<Path> files = listDataFiles(target);
                if (files.isEmpty()) {
                    throw new IllegalArgumentException("目录下未找到可读取的数据文件（支持 csv/tsv/txt）：" + target);
                }
                List<Map<String, Object>> rows = new ArrayList<>();
                for (Path file : files) {
                    if (rows.size() >= maxRows) {
                        break;
                    }
                    rows.addAll(readFileRows(file, config, charset, hasHeader, maxRows - rows.size()));
                }
                return rows;
            }
            // 兼容旧配置：path 直接指向单个文件
            return readFileRows(target, config, charset, hasHeader, maxRows);
        } catch (Exception e) {
            throw new IllegalStateException("文件采集失败：" + e.getMessage(), e);
        }
    }

    /**
     * 解析采集目标：rootPath（根目录）优先；同时配置相对 path 时拼接为其子路径（禁止绝对路径、.. 与越界）；
     * 仅配置 path（旧配置）时直接使用 path。
     */
    private Path resolveTarget(Map<String, Object> config) {
        String rootPath = str(config.get("rootPath"));
        String path = str(config.get("path"));
        if (StringUtils.hasText(rootPath) && !"null".equals(rootPath.trim())) {
            Path base = Paths.get(rootPath.trim()).toAbsolutePath().normalize();
            if (StringUtils.hasText(path) && !"null".equals(path.trim())) {
                String rawRel = path.trim();
                if (rawRel.contains("..") || rawRel.chars().anyMatch(c -> c < 0x20)) {
                    throw new IllegalArgumentException("文件子路径禁止包含 .. 或控制字符：" + rawRel);
                }
                Path rel = Paths.get(rawRel);
                if (rel.isAbsolute()) {
                    throw new IllegalArgumentException("文件子路径必须为相对路径，禁止绝对路径：" + rawRel);
                }
                boolean allowSubdir = !"false".equalsIgnoreCase(str(config.get("allowSubdir")));
                if (!allowSubdir && (rawRel.contains("/") || rawRel.contains("\\"))) {
                    throw new IllegalArgumentException("当前数据源不允许访问子目录：" + rawRel);
                }
                Path target = base.resolve(rel).normalize();
                if (!target.startsWith(base)) {
                    throw new IllegalArgumentException("文件路径越界（超出根目录）：" + rawRel);
                }
                return target;
            }
            return base;
        }
        if (!StringUtils.hasText(path) || "null".equals(path.trim())) {
            throw new IllegalArgumentException("文件数据源缺少本地目录地址 path");
        }
        return Paths.get(path.trim());
    }

    private List<Path> listDataFiles(Path dir) throws Exception {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return !name.startsWith(".") && !name.startsWith("~$") && SUPPORTED_EXT.contains(extensionOf(p));
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }
    }

    private List<Map<String, Object>> readFileRows(Path file, Map<String, Object> config, Charset charset,
                                                   boolean hasHeader, int maxRows) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (maxRows <= 0) {
            return rows;
        }
        String delimiter = delimiterFor(config, file);
        try (BufferedReader reader = Files.newBufferedReader(file, charset)) {
            String first = reader.readLine();
            if (first == null) {
                return rows;
            }
            List<String> header = null;
            if (hasHeader) {
                header = splitCsv(stripBom(first), delimiter);
            } else {
                addRow(rows, splitCsv(stripBom(first), delimiter), null);
            }
            String line;
            while (rows.size() < maxRows && (line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                addRow(rows, splitCsv(line, delimiter), header);
            }
        }
        return rows;
    }

    private List<Map<String, Object>> parseLines(List<String> lines, String delimiter, boolean hasHeader, int maxRows) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (lines.isEmpty()) {
            return rows;
        }
        List<String> header = hasHeader ? splitCsv(stripBom(lines.get(0)), delimiter) : null;
        int from = hasHeader ? 1 : 0;
        if (!hasHeader && !lines.get(0).isBlank()) {
            addRow(rows, splitCsv(stripBom(lines.get(0)), delimiter), null);
            from = 1;
        }
        for (int i = from; i < lines.size() && rows.size() < maxRows; i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            addRow(rows, splitCsv(line, delimiter), header);
        }
        return rows;
    }

    private void addRow(List<Map<String, Object>> rows, List<String> cells, List<String> header) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int c = 0; c < cells.size(); c++) {
            String key = header != null && c < header.size() ? header.get(c) : null;
            if (!StringUtils.hasText(key)) {
                key = "col" + (c + 1);
            }
            row.put(key.trim(), cells.get(c));
        }
        if (!row.isEmpty()) {
            rows.add(row);
        }
    }

    private List<String> readUrl(String url, Charset charset) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<byte[]> resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }
        return new String(resp.body(), charset).lines().toList();
    }

    private Charset charsetOf(Map<String, Object> config) {
        String encoding = str(config.get("encoding"));
        try {
            return Charset.forName(StringUtils.hasText(encoding) ? encoding.trim() : "UTF-8");
        } catch (Exception e) {
            throw new IllegalArgumentException("不支持的编码：" + encoding);
        }
    }

    /** 分隔符：优先取配置；未配置时按文件扩展名推断（TSV 用制表符，其余逗号）。 */
    private String delimiterFor(Map<String, Object> config, Path file) {
        String configured = str(config.get("delimiter"));
        if (StringUtils.hasText(configured)) {
            String d = configured.trim();
            if ("\\t".equals(d) || "TAB".equalsIgnoreCase(d)) {
                return "\t";
            }
            return d;
        }
        if (file != null && "tsv".equalsIgnoreCase(extensionOf(file))) {
            return "\t";
        }
        return ",";
    }

    private String extensionOf(Path file) {
        String name = file.getFileName().toString();
        int idx = name.lastIndexOf('.');
        return idx < 0 || idx == name.length() - 1 ? "" : name.substring(idx + 1).toLowerCase(Locale.ROOT);
    }

    private String stripBom(String text) {
        return text != null && text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** 支持双引号包裹与转义（""）。 */
    private List<String> splitCsv(String line, String delimiter) {
        List<String> cells = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        char delim = delimiter.isEmpty() ? ',' : delimiter.charAt(0);
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (ch == delim && !quoted) {
                cells.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        cells.add(cur.toString());
        return cells;
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
