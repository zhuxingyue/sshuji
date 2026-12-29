package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.CollectionResultTables;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * 数据服务适配器：对接已开发的采集执行服务 collection_execute_service。
 * conn_config: {baseUrl, platform, platformName, endpoint, statusPath, params{}, resultTable?, incrementalColumn?, waitTimeoutSeconds?, pollIntervalSeconds?}
 * 执行流程：触发采集（同步返回提交结果）→ 轮询 status 等待后台任务完成 → 按结果表映射从采集服务结果库增量读取新增行，
 * 返回给 CollectExecutor 走平台统一的字段映射/去重/质量/结果表入库流程。
 */
@Component
public class DataServiceSourceAdapter implements SourceAdapter {

    private static final Pattern IDENT = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ObjectMapper objectMapper;
    private final JdbcTemplate collectionJdbc;

    @Value("${sdp.collection-service.wait-timeout-seconds:1800}")
    private long waitTimeoutSeconds;

    @Value("${sdp.collection-service.poll-interval-seconds:3}")
    private long pollIntervalSeconds;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public DataServiceSourceAdapter(ObjectMapper objectMapper,
                                    @Qualifier("collectionResultJdbcTemplate") JdbcTemplate collectionJdbc) {
        this.objectMapper = objectMapper;
        this.collectionJdbc = collectionJdbc;
    }

    @Override
    public String type() {
        return "SERVICE";
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        long start = System.currentTimeMillis();
        try {
            String baseUrl = requiredBaseUrl(config);
            String endpoint = str(config.get("endpoint"));
            String path = firstText(config.get("statusPath"), deriveStatusPath(endpoint));
            if (!StringUtils.hasText(path)) {
                throw new IllegalArgumentException("数据服务缺少 statusPath 或 endpoint");
            }
            HttpResult res = get(config, baseUrl, path, Map.of(), 10);
            long latency = System.currentTimeMillis() - start;
            if (res.status >= 300) {
                return new ProbeResult(false, latency, "采集服务返回 HTTP " + res.status);
            }
            JsonNode root = parse(res.body);
            int code = root != null && root.has("code") ? root.get("code").asInt(-1) : 0;
            if (code != 0) {
                return new ProbeResult(false, latency, "采集服务状态异常：" + safeText(root, "msg"));
            }
            String state = "采集服务可达";
            JsonNode data = root == null ? null : root.get("data");
            if (data != null && data.isObject()) {
                boolean running = data.path("running").asBoolean(false);
                state = running ? "采集服务可达，任务运行中" : "采集服务可达，任务空闲";
                String lastError = text(data.get("last_error"));
                String lastEnd = text(data.get("last_end"));
                if (StringUtils.hasText(lastError)) {
                    state += "，最近失败：" + lastError;
                } else if (StringUtils.hasText(lastEnd)) {
                    state += "，最近完成：" + lastEnd;
                }
            }
            // 同时校验结果库结果表是否可读取，避免触发采集后才发现外部库配置不可用
            List<ResolvedTarget> targets = resolveTargets(config, endpoint);
            if (targets.isEmpty()) {
                // 服务状态类接口（collectionService）不产出数据表
                return new ProbeResult(true, latency, state + "，服务状态接口（无结果表）");
            }
            List<String> readable = new ArrayList<>();
            for (ResolvedTarget target : targets) {
                try {
                    collectionJdbc.queryForList("SELECT 1 FROM `" + target.table() + "` LIMIT 1");
                    readable.add(target.table());
                } catch (Exception e) {
                    return new ProbeResult(false, latency,
                            state + "，结果表 " + target.table() + " 读取失败：" + rootMessage(e));
                }
            }
            state += "，结果表 " + String.join("、", readable) + " 可读取";
            return new ProbeResult(true, latency, state);
        } catch (Exception e) {
            return new ProbeResult(false, System.currentTimeMillis() - start, "连接失败：" + e.getMessage());
        }
    }

    @Override
    public List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows) {
        String baseUrl = requiredBaseUrl(config);
        String endpoint = str(config.get("endpoint"));
        if (!StringUtils.hasText(endpoint)) {
            throw new IllegalArgumentException("数据服务缺少 endpoint");
        }
        Map<String, String> params = flattenParams(config.get("params"));
        List<ResolvedTarget> targets = resolveTargets(config, endpoint);
        if (targets.isEmpty()) {
            // 服务状态类接口（collectionService）不产出结果行，无需触发与等待
            return List.of();
        }
        String statusPath = firstText(config.get("statusPath"), deriveStatusPath(endpoint));
        Map<String, String> watermarks = flattenWatermarks(config);
        boolean multi = targets.size() > 1;
        boolean skipTrigger = Boolean.parseBoolean(String.valueOf(config.get(SourceAdapter.SKIP_TRIGGER)));

        // 增量基线：优先取各表上一次成功批次水位；首次执行取触发前结果表最大值，只拉取本次新增行
        Map<String, Object> baselines = new LinkedHashMap<>();
        for (ResolvedTarget target : targets) {
            Object baseline = watermarks.get(target.table());
            if (!StringUtils.hasText(str(baseline)) && !multi) {
                baseline = firstText(watermarks.get(""), str(config.get("watermarkValue")));
            }
            if (!StringUtils.hasText(str(baseline))) {
                baseline = queryMax(target.table(), target.incrementalColumn());
            }
            baselines.put(target.table(), baseline);
        }
        if (skipTrigger) {
            // 多轮排空：采集服务本次已触发完成，后续轮次只按新水位读取结果库
            putWatermarkFields(config, targets);
        } else {
            StatusSnapshot before = StringUtils.hasText(statusPath) ? readStatus(config, baseUrl, statusPath) : null;
            String triggerTime = LocalDateTime.now().format(TS_FMT);

            HttpResult res;
            try {
                res = get(config, baseUrl, endpoint, params, 30);
            } catch (Exception e) {
                throw new IllegalStateException("数据服务触发失败：" + e.getMessage(), e);
            }
            if (res.status >= 300) {
                throw new IllegalStateException("数据服务触发失败：HTTP " + res.status);
            }
            JsonNode root = parseSafe(res.body);
            int code = root != null && root.has("code") ? root.get("code").asInt(-1) : 0;
            String message = root == null ? res.body : firstText(root.get("msg"), root.get("data"));
            if (code != 0) {
                throw new IllegalStateException("数据服务触发失败：" + (StringUtils.hasText(message) ? message : "code=" + code));
            }
            putWatermarkFields(config, targets);
            // 兼容返回结构化行数组的接口；采集服务的触发接口默认只返回提交结果
            List<Map<String, Object>> direct = extractRows(root, maxRows);
            if (!direct.isEmpty()) {
                return direct;
            }
            if (!StringUtils.hasText(statusPath)) {
                throw new IllegalStateException("数据服务缺少状态查询接口 statusPath，无法等待采集完成");
            }
            waitForCompletion(baseUrl, statusPath, before, triggerTime, config);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ResolvedTarget target : targets) {
            Object baseline = baselines.get(target.table());
            List<Map<String, Object>> part = queryRows(target,
                    StringUtils.hasText(str(baseline)) ? baseline : null, maxRows);
            if (multi) {
                for (Map<String, Object> row : part) {
                    row.put(SourceAdapter.RESULT_TABLE_MARKER, target.table());
                }
            }
            rows.addAll(part);
        }
        return rows;
    }

    private void putWatermarkFields(Map<String, Object> config, List<ResolvedTarget> targets) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (ResolvedTarget target : targets) {
            fields.put(target.table(), target.incrementalColumn());
        }
        config.put("tableWatermarkFields", fields);
        config.putIfAbsent("watermarkField", targets.get(0).incrementalColumn());
    }

    private Map<String, String> flattenWatermarks(Map<String, Object> config) {
        Map<String, String> out = new LinkedHashMap<>();
        Object raw = config.get("watermarks");
        if (raw instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null && StringUtils.hasText(String.valueOf(v))) {
                    out.put(String.valueOf(k), String.valueOf(v));
                }
            });
        } else if (raw instanceof String s && StringUtils.hasText(s)) {
            try {
                Map<?, ?> map = objectMapper.readValue(s, LinkedHashMap.class);
                map.forEach((k, v) -> {
                    if (k != null && v != null && StringUtils.hasText(String.valueOf(v))) {
                        out.put(String.valueOf(k), String.valueOf(v));
                    }
                });
            } catch (Exception ignored) {
                // 水位 JSON 非法时按首次执行处理
            }
        }
        return out;
    }

    /**
     * 只读采样结果表（不触发采集）：按连接配置解析结果表，从采集服务结果库读取少量样例行，
     * 供 get_source_schema 推断字段；状态类接口（无结果表）返回空列表。
     */
    public List<Map<String, Object>> sampleResult(Map<String, Object> config, int maxRows) {
        String endpoint = str(config.get("endpoint"));
        if (!StringUtils.hasText(endpoint)) {
            throw new IllegalArgumentException("数据服务缺少 endpoint");
        }
        List<ResolvedTarget> targets = resolveTargets(config, endpoint);
        if (targets.isEmpty()) {
            return List.of();
        }
        int limit = Math.max(1, maxRows);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ResolvedTarget target : targets) {
            if (rows.size() >= limit) {
                break;
            }
            int remain = limit - rows.size();
            try {
                List<Map<String, Object>> part = collectionJdbc.query(
                        "SELECT * FROM `" + target.table() + "` LIMIT ?",
                        ps -> ps.setInt(1, remain), rs -> {
                            ResultSetMetaData meta = rs.getMetaData();
                            int columnCount = meta.getColumnCount();
                            List<Map<String, Object>> out = new ArrayList<>();
                            while (rs.next()) {
                                Map<String, Object> row = new LinkedHashMap<>();
                                for (int i = 1; i <= columnCount; i++) {
                                    row.put(meta.getColumnLabel(i), normalizeValue(rs.getObject(i)));
                                }
                                out.add(row);
                            }
                            return out;
                        });
                rows.addAll(part);
            } catch (DataAccessException e) {
                if (rows.isEmpty()) {
                    throw new IllegalStateException("读取采集服务结果表失败（" + target.table() + "）：" + rootMessage(e), e);
                }
            }
        }
        return rows;
    }

    private List<ResolvedTarget> resolveTargets(Map<String, Object> config, String endpoint) {
        List<CollectionResultTables.ResultTableDef> catalog = CollectionResultTables.tablesFor(endpoint);
        List<ResolvedTarget> targets = new ArrayList<>();
        Object raw = config.get("resultTables");
        if (raw instanceof String s && StringUtils.hasText(s)) {
            try {
                raw = objectMapper.readValue(s, List.class);
            } catch (Exception e) {
                throw new IllegalArgumentException("结果表配置不是合法的 JSON 数组");
            }
        }
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                String table = null;
                String column = null;
                if (item instanceof Map<?, ?> m) {
                    Object t = m.get("table");
                    table = t == null ? null : String.valueOf(t);
                    Object c = m.get("incrementalColumn");
                    column = c == null ? null : String.valueOf(c);
                } else if (item != null) {
                    table = String.valueOf(item);
                }
                if (!StringUtils.hasText(table)) {
                    continue;
                }
                ResolvedTarget target = buildTarget(endpoint, table, column);
                if (targets.stream().noneMatch(t -> t.table().equals(target.table()))) {
                    targets.add(target);
                }
            }
        }
        if (targets.isEmpty()) {
            String table = str(config.get("resultTable"));
            if (!StringUtils.hasText(table)) {
                if (CollectionResultTables.isStatusOnly(endpoint)) {
                    return targets;
                }
                if (catalog.isEmpty()) {
                    throw new IllegalStateException("采集接口未配置结果表映射，请在数据源连接配置中指定 resultTable：" + endpoint);
                }
                table = catalog.get(0).table();
            }
            targets.add(buildTarget(endpoint, table, str(config.get("incrementalColumn"))));
        }
        return targets;
    }

    private ResolvedTarget buildTarget(String endpoint, String rawTable, String rawColumn) {
        String table = rawTable == null ? "" : rawTable.trim();
        if (!StringUtils.hasText(table) || !IDENT.matcher(table).matches()) {
            throw new IllegalArgumentException("非法结果表名：" + table);
        }
        String column = rawColumn == null ? "" : rawColumn.trim();
        if (!StringUtils.hasText(column)) {
            CollectionResultTables.ResultTableDef def = CollectionResultTables.find(endpoint, table);
            column = def != null ? def.incrementalColumn() : "id";
        }
        column = column.trim();
        if (!IDENT.matcher(column).matches()) {
            throw new IllegalArgumentException("非法增量字段名：" + column);
        }
        return new ResolvedTarget(table, column);
    }

    private Object queryMax(String table, String column) {
        try {
            return collectionJdbc.queryForObject(
                    "SELECT MAX(`" + column + "`) FROM `" + table + "`", Object.class);
        } catch (DataAccessException e) {
            throw new IllegalStateException("读取采集服务结果表失败（" + table + "）：" + rootMessage(e), e);
        }
    }

    private List<Map<String, Object>> queryRows(ResolvedTarget target, Object baseline, int maxRows) {
        StringBuilder sql = new StringBuilder("SELECT * FROM `").append(target.table()).append("`");
        List<Object> args = new ArrayList<>();
        if (baseline != null && StringUtils.hasText(String.valueOf(baseline))) {
            sql.append(" WHERE `").append(target.incrementalColumn()).append("` > ?");
            args.add(baseline);
        }
        sql.append(" ORDER BY `").append(target.incrementalColumn()).append("` ASC LIMIT ?");
        args.add(maxRows);
        try {
            return collectionJdbc.query(sql.toString(), ps -> {
                for (int i = 0; i < args.size(); i++) {
                    ps.setObject(i + 1, args.get(i));
                }
            }, rs -> {
                ResultSetMetaData meta = rs.getMetaData();
                int columnCount = meta.getColumnCount();
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= columnCount; i++) {
                        row.put(meta.getColumnLabel(i), normalizeValue(rs.getObject(i)));
                    }
                    rows.add(row);
                }
                return rows;
            });
        } catch (DataAccessException e) {
            throw new IllegalStateException("读取采集服务结果表失败（" + target.table() + "）：" + rootMessage(e), e);
        }
    }

    private Object normalizeValue(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(TS_FMT);
        }
        if (value instanceof java.sql.Date d) {
            return d.toLocalDate().toString();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt.format(TS_FMT);
        }
        if (value instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        return value;
    }

    private StatusSnapshot readStatus(Map<String, Object> config, String baseUrl, String statusPath) {
        try {
            HttpResult st = get(config, baseUrl, statusPath, Map.of(), 10);
            if (st.status >= 300) {
                return null;
            }
            JsonNode sroot = parseSafe(st.body);
            if (sroot == null) {
                return null;
            }
            int code = sroot.has("code") ? sroot.get("code").asInt(-1) : 0;
            if (code != 0) {
                return null;
            }
            JsonNode data = sroot.get("data");
            if (data == null || !data.isObject()) {
                return null;
            }
            return new StatusSnapshot(
                    data.path("running").asBoolean(false),
                    text(data.get("last_start")),
                    text(data.get("last_end")),
                    text(data.get("last_error")));
        } catch (Exception e) {
            return null;
        }
    }

    private void waitForCompletion(String baseUrl, String statusPath, StatusSnapshot before,
                                   String triggerTime, Map<String, Object> config) {
        long timeoutSeconds = longConfig(config.get("waitTimeoutSeconds"), waitTimeoutSeconds);
        long intervalMs = Math.max(200L, longConfig(config.get("pollIntervalSeconds"), pollIntervalSeconds) * 1000L);
        long deadline = System.currentTimeMillis() + Math.max(1L, timeoutSeconds) * 1000L;
        StatusSnapshot last = null;
        int statusFailures = 0;
        while (true) {
            StatusSnapshot s = readStatus(config, baseUrl, statusPath);
            if (s != null) {
                statusFailures = 0;
                last = s;
                boolean changed = before == null
                        || !Objects.equals(before.lastStart(), s.lastStart())
                        || !Objects.equals(before.lastEnd(), s.lastEnd());
                boolean afterTrigger = s.lastStart() != null && s.lastStart().compareTo(triggerTime) >= 0;
                // 触发前已在运行的任务结束时 last_start 仍为旧值，不能当作本次触发完成
                boolean stale = before != null && s.lastStart() != null
                        && s.lastStart().equals(before.lastStart());
                if (!s.running() && StringUtils.hasText(s.lastEnd()) && (changed || afterTrigger) && !stale) {
                    if (StringUtils.hasText(s.lastError())) {
                        throw new IllegalStateException("采集服务任务执行失败：" + s.lastError());
                    }
                    return;
                }
            } else {
                statusFailures++;
                if (statusFailures >= 3) {
                    throw new IllegalStateException("获取采集服务任务状态失败，请检查采集服务是否正常运行："
                            + baseUrl + statusPath);
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                String state = last == null ? ""
                        : "，最近状态 running=" + last.running() + " last_start=" + last.lastStart()
                        + " last_end=" + last.lastEnd();
                throw new IllegalStateException("等待采集服务任务完成超时（" + timeoutSeconds + "秒）" + state);
            }
            try {
                Thread.sleep(intervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待采集服务任务被中断", e);
            }
        }
    }

    private long longConfig(Object raw, long fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            long v = Long.parseLong(String.valueOf(raw).trim());
            return v > 0 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private HttpResult get(Map<String, Object> config, String baseUrl, String path,
                           Map<String, String> params, int timeoutSeconds) throws Exception {
        String url = joinUrl(baseUrl, path);
        String query = buildQuery(params);
        if (StringUtils.hasText(query)) {
            url = url + (url.contains("?") ? "&" : "?") + query;
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        Object rawHeaders = config == null ? null : config.get("headers");
        if (rawHeaders instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    headers.put(String.valueOf(k), String.valueOf(v));
                }
            });
        } else if (rawHeaders instanceof String s && s.trim().startsWith("{")) {
            try {
                Map<?, ?> map = objectMapper.readValue(s, LinkedHashMap.class);
                map.forEach((k, v) -> {
                    if (k != null && v != null) {
                        headers.put(String.valueOf(k), String.valueOf(v));
                    }
                });
            } catch (Exception ignored) {
                // 非合法 JSON 时忽略请求头配置
            }
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .GET();
        headers.forEach(builder::header);
        HttpRequest request = builder.build();
        HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
        return new HttpResult(resp.statusCode(), resp.body());
    }

    private String requiredBaseUrl(Map<String, Object> config) {
        String baseUrl = str(config.get("baseUrl"));
        if (!StringUtils.hasText(baseUrl)) {
            throw new IllegalArgumentException("数据服务缺少 baseUrl");
        }
        return baseUrl.trim();
    }

    private String joinUrl(String baseUrl, String path) {
        String p = path.trim();
        if (p.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            return p;
        }
        String base = baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String right = p.startsWith("/") ? p : "/" + p;
        return base + right;
    }

    private String buildQuery(Map<String, String> params) {
        if (params.isEmpty()) {
            return null;
        }
        StringJoiner joiner = new StringJoiner("&");
        params.forEach((k, v) -> joiner.add(URLEncoder.encode(k, StandardCharsets.UTF_8)
                + "=" + URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return joiner.toString();
    }

    /** params 兼容 Map 与逗号拼接后的 JSON 字符串。 */
    private Map<String, String> flattenParams(Object raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) {
            return out;
        }
        Map<?, ?> map = null;
        if (raw instanceof Map<?, ?> m) {
            map = m;
        } else if (raw instanceof String s && StringUtils.hasText(s)) {
            try {
                map = objectMapper.readValue(s, LinkedHashMap.class);
            } catch (Exception e) {
                return out;
            }
        }
        if (map == null) {
            return out;
        }
        map.forEach((k, v) -> {
            if (k == null || v == null) {
                return;
            }
            String text = String.valueOf(v).trim();
            if (StringUtils.hasText(text)) {
                out.put(String.valueOf(k), text);
            }
        });
        return out;
    }

    private String deriveStatusPath(String endpoint) {
        if (!StringUtils.hasText(endpoint)) {
            return null;
        }
        if (endpoint.contains("/supplement/") && endpoint.startsWith("/collection/lp/")) {
            return "/collection/lp/luoPan/data/status";
        }
        if (endpoint.startsWith("/collection/fg/")) {
            return "/collection/fg/room/data/status";
        }
        if (endpoint.startsWith("/collection/fgsj/")) {
            return "/collection/fgsj/data/status";
        }
        if (endpoint.startsWith("/collection/dd/")) {
            return "/collection/dd/activity/data/status";
        }
        if (endpoint.startsWith("/collection/jxlm/")) {
            return "/collection/jxlm/order/data/status";
        }
        if (endpoint.startsWith("/collection/jdzb/")) {
            return "/collection/jdzb/data/status";
        }
        if (endpoint.startsWith("/collection/pdd/")) {
            return "/collection/pdd/data/status";
        }
        if (endpoint.startsWith("/collection/tb/")) {
            return "/collection/tb/data/status";
        }
        return null;
    }

    private List<Map<String, Object>> extractRows(JsonNode root, int maxRows) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (root == null || !root.isObject()) {
            return rows;
        }
        JsonNode array = null;
        if (root.has("rows") && root.get("rows").isArray()) {
            array = root.get("rows");
        } else if (root.has("list") && root.get("list").isArray()) {
            array = root.get("list");
        } else if (root.has("data") && root.get("data").isArray()) {
            array = root.get("data");
        }
        if (array == null) {
            return rows;
        }
        for (JsonNode item : array) {
            if (rows.size() >= maxRows) {
                break;
            }
            if (item.isObject()) {
                rows.add(objectMapper.convertValue(item, LinkedHashMap.class));
            } else {
                Map<String, Object> single = new LinkedHashMap<>();
                single.put("value", item.isValueNode() ? item.asText() : item.toString());
                rows.add(single);
            }
        }
        return rows;
    }

    private JsonNode parse(String body) throws Exception {
        if (!StringUtils.hasText(body)) {
            return null;
        }
        return objectMapper.readTree(body);
    }

    private JsonNode parseSafe(String body) {
        try {
            return parse(body);
        } catch (Exception e) {
            return null;
        }
    }

    private String safeText(JsonNode root, String field) {
        if (root == null) {
            return "";
        }
        return String.valueOf(text(root.get(field)));
    }

    private String firstText(Object... values) {
        for (Object v : values) {
            String s = text(v);
            if (StringUtils.hasText(s)) {
                return s;
            }
        }
        return null;
    }

    private String text(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof JsonNode node) {
            if (node.isNull()) {
                return null;
            }
            return node.isTextual() ? node.asText() : node.toString();
        }
        return String.valueOf(value);
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String msg = cur.getMessage();
        return StringUtils.hasText(msg) ? msg : cur.getClass().getSimpleName();
    }

    private record HttpResult(int status, String body) {
    }

    private record ResolvedTarget(String table, String incrementalColumn) {
    }

    private record StatusSnapshot(boolean running, String lastStart, String lastEnd, String lastError) {
    }
}
