package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.CollectionResultTables;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.module.m2source.application.CollectionServiceCatalogService;
import com.company.sdp.module.m2source.application.CollectionServiceNodeService;
import com.company.sdp.module.m2source.dto.CollectionServiceActionDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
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
import java.util.Locale;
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
@Slf4j
public class DataServiceSourceAdapter implements SourceAdapter {

    private static final Pattern IDENT = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ObjectMapper objectMapper;
    private final JdbcTemplate collectionJdbc;
    private final CollectionServiceCatalogService collectionServiceCatalogService;
    private final CollectionServiceNodeService collectionServiceNodeService;

    @Value("${sdp.collection-service.wait-timeout-seconds:1800}")
    private long waitTimeoutSeconds;

    @Value("${sdp.collection-service.poll-interval-seconds:3}")
    private long pollIntervalSeconds;

    @Value("${sdp.collection-service.adopt-running-task:true}")
    private boolean adoptRunningTask;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public DataServiceSourceAdapter(ObjectMapper objectMapper,
                                    @Qualifier("collectionResultJdbcTemplate") JdbcTemplate collectionJdbc,
                                    CollectionServiceCatalogService collectionServiceCatalogService,
                                    CollectionServiceNodeService collectionServiceNodeService) {
        this.objectMapper = objectMapper;
        this.collectionJdbc = collectionJdbc;
        this.collectionServiceCatalogService = collectionServiceCatalogService;
        this.collectionServiceNodeService = collectionServiceNodeService;
    }

    @Override
    public String type() {
        return "SERVICE";
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> effective = resolveRuntimeConfig(config);
            String endpoint = str(effective.get("endpoint"));
            String path = firstText(effective.get("statusPath"), deriveStatusPath(endpoint));
            if (!StringUtils.hasText(path)) {
                throw new IllegalArgumentException("数据服务缺少 statusPath 或 endpoint");
            }
            List<String> baseUrls = resolveBaseUrls(effective);
            String state = null;
            String reachableBase = null;
            String lastError = null;
            for (String candidate : baseUrls) {
                try {
                    HttpResult res = get(effective, candidate, path, Map.of(), 10);
                    if (res.status >= 300) {
                        lastError = "节点 " + candidate + " 返回 HTTP " + res.status;
                        continue;
                    }
                    JsonNode root = parse(res.body);
                    int code = root != null && root.has("code") ? root.get("code").asInt(-1) : 0;
                    if (code != 0) {
                        lastError = "节点 " + candidate + " 状态异常：" + safeText(root, "msg");
                        continue;
                    }
                    String nodeState = "采集服务可达";
                    JsonNode data = root == null ? null : root.get("data");
                    if (data != null && data.isObject()) {
                        boolean running = data.path("running").asBoolean(false);
                        nodeState = running ? "采集服务可达，任务运行中" : "采集服务可达，任务空闲";
                        String lastErrorText = text(data.get("last_error"));
                        String lastEnd = text(data.get("last_end"));
                        if (StringUtils.hasText(lastErrorText)) {
                            nodeState += "，最近失败：" + lastErrorText;
                        } else if (StringUtils.hasText(lastEnd)) {
                            nodeState += "，最近完成：" + lastEnd;
                        }
                    }
                    state = baseUrls.size() > 1 ? nodeState + "（节点 " + candidate + "）" : nodeState;
                    reachableBase = candidate;
                    break;
                } catch (Exception e) {
                    lastError = "节点 " + candidate + " 连接失败：" + e.getMessage();
                }
            }
            long latency = System.currentTimeMillis() - start;
            if (reachableBase == null) {
                return new ProbeResult(false, latency, lastError != null ? lastError : "未找到可用的采集服务节点");
            }
            // 同时校验结果库结果表是否可读取，避免触发采集后才发现外部库配置不可用
            List<ResolvedTarget> targets = resolveTargets(effective, endpoint);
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
        Map<String, Object> effective = resolveRuntimeConfig(config);
        List<String> baseUrls = resolveBaseUrls(effective);
        String endpoint = str(effective.get("endpoint"));
        if (!StringUtils.hasText(endpoint)) {
            throw new IllegalArgumentException("数据服务缺少 endpoint");
        }
        Map<String, String> params = flattenParams(effective.get("params"));
        List<ResolvedTarget> targets = resolveTargets(effective, endpoint);
        if (targets.isEmpty()) {
            // 服务状态类接口（collectionService）不产出结果行，无需触发与等待
            return List.of();
        }
        String statusPath = firstText(effective.get("statusPath"), deriveStatusPath(endpoint));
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
            StatusSnapshot before = StringUtils.hasText(statusPath) ? readStatus(effective, baseUrls, statusPath) : null;
            String triggerTime = LocalDateTime.now().format(TS_FMT);

            String triggerNode = null;
            String triggerError = null;
            JsonNode root = null;
            boolean adoptedExisting = false;
            for (int i = 0; i < baseUrls.size(); i++) {
                String candidate = baseUrls.get(i);
                HttpResult res;
                try {
                    res = request(effective, candidate, endpoint, params, 30,
                            str(effective.get("httpMethod")), str(effective.get("paramLocation")));
                } catch (Exception e) {
                    triggerError = "节点 " + candidate + " 请求失败：" + e.getMessage();
                    if (i + 1 < baseUrls.size()) {
                        log.warn("数据服务触发失败，切换下一节点重试：{}", triggerError);
                        continue;
                    }
                    throw new IllegalStateException("数据服务触发失败：" + triggerError, e);
                }
                if (res.status >= 500 && i + 1 < baseUrls.size()) {
                    triggerError = "节点 " + candidate + " 返回 HTTP " + res.status;
                    log.warn("数据服务触发返回服务端错误，切换下一节点重试：{}", triggerError);
                    continue;
                }
                if (res.status >= 300) {
                    throw new IllegalStateException("数据服务触发失败：HTTP " + res.status + "（节点 " + candidate + "）");
                }
                root = parseSafe(res.body);
                int code = root != null && root.has("code") ? root.get("code").asInt(-1) : 0;
                String message = root == null ? res.body : firstText(root.get("msg"), root.get("data"));
                if (code != 0) {
                    if (code == 1 && adoptRunningTask && isAlreadyRunningMessage(message)) {
                        // 同平台任务已在任意实例运行（Redis 全局锁），沿用现有任务继续等待完成
                        adoptedExisting = true;
                        log.info("数据服务触发返回任务已在运行，沿用现有任务等待完成：{}（节点 {}）", message, candidate);
                    } else {
                        throw new IllegalStateException("数据服务触发失败："
                                + (StringUtils.hasText(message) ? message : "code=" + code));
                    }
                }
                triggerNode = candidate;
                break;
            }
            if (triggerNode == null) {
                throw new IllegalStateException("数据服务触发失败："
                        + (triggerError == null ? "没有可用节点" : triggerError));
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
            List<String> statusBaseUrls = preferFirst(baseUrls, triggerNode);
            waitForCompletion(statusBaseUrls, statusPath, before, triggerTime, effective, adoptedExisting);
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
        Map<String, Object> effective = resolveRuntimeConfig(config);
        String endpoint = str(effective.get("endpoint"));
        if (!StringUtils.hasText(endpoint)) {
            throw new IllegalArgumentException("数据服务缺少 endpoint");
        }
        List<ResolvedTarget> targets = resolveTargets(effective, endpoint);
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

    /**
     * 解析运行时有效配置：数据源仅保存 serviceId/actionId 引用时，按数据服务目录最新配置覆盖
     * endpoint / statusPath / 请求方式 / 参数位置 / 结果表 / 等待轮询参数，并合并参数默认值与必填校验。
     * 未引用数据服务目录（旧数据源）时保持原连接配置。
     */
    private Map<String, Object> resolveRuntimeConfig(Map<String, Object> config) {
        Map<String, Object> effective = new LinkedHashMap<>();
        if (config != null) {
            effective.putAll(config);
        }
        CollectionServiceCatalogService.ActionRuntime runtime = null;
        String actionId = str(config == null ? null : config.get("actionId"));
        String serviceId = str(config == null ? null : config.get("serviceId"));
        String endpoint = str(config == null ? null : config.get("endpoint"));
        if (StringUtils.hasText(actionId)) {
            runtime = collectionServiceCatalogService.requireRuntimeAction(actionId.trim());
            if (StringUtils.hasText(serviceId) && !serviceId.trim().equals(runtime.serviceId())) {
                throw new IllegalArgumentException("数据源引用的服务功能不属于所选数据服务：" + actionId);
            }
        } else if (StringUtils.hasText(serviceId) && StringUtils.hasText(endpoint)) {
            runtime = collectionServiceCatalogService.findRuntimeAction(serviceId.trim(), endpoint.trim());
        }
        if (runtime == null) {
            return effective;
        }
        effective.put("serviceId", runtime.serviceId());
        effective.put("serviceCode", runtime.serviceCode());
        effective.put("actionId", runtime.actionId());
        effective.put("actionCode", runtime.actionCode());
        effective.put("endpoint", runtime.endpoint());
        if (StringUtils.hasText(runtime.statusPath())) {
            effective.put("statusPath", runtime.statusPath());
        }
        effective.put("httpMethod", runtime.httpMethod());
        effective.put("paramLocation", runtime.paramLocation());
        effective.put("statusOnly", runtime.statusOnly());
        effective.put("__catalogTables", runtime.resultTables());
        if (runtime.waitTimeoutSeconds() != null) {
            effective.put("waitTimeoutSeconds", runtime.waitTimeoutSeconds());
        }
        if (runtime.pollIntervalSeconds() != null) {
            effective.put("pollIntervalSeconds", runtime.pollIntervalSeconds());
        }
        Map<String, String> merged = flattenParams(config == null ? null : config.get("params"));
        if (runtime.params() != null) {
            for (CollectionServiceActionDTO.ParamDef def : runtime.params()) {
                if (def == null || !StringUtils.hasText(def.getName())) {
                    continue;
                }
                String value = merged.get(def.getName());
                if (!StringUtils.hasText(value) && StringUtils.hasText(def.getDefaultValue())) {
                    value = def.getDefaultValue().trim();
                    merged.put(def.getName(), value);
                }
                if (!StringUtils.hasText(value) && Boolean.TRUE.equals(def.getRequired())) {
                    String label = StringUtils.hasText(def.getLabel()) ? def.getLabel() : def.getName();
                    throw new IllegalArgumentException("数据服务功能【" + runtime.actionName() + "】缺少必填参数：" + label);
                }
            }
        }
        effective.put("params", merged);
        return effective;
    }

    private List<ResolvedTarget> resolveTargets(Map<String, Object> config, String endpoint) {
        List<TableDef> catalog = catalogTables(config, endpoint);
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
                ResolvedTarget target = buildTarget(endpoint, table, column, catalog);
                if (targets.stream().noneMatch(t -> t.table().equals(target.table()))) {
                    targets.add(target);
                }
            }
        }
        if (targets.isEmpty()) {
            String table = str(config.get("resultTable"));
            if (!StringUtils.hasText(table)) {
                if (isStatusOnly(config, endpoint)) {
                    return targets;
                }
                if (catalog.isEmpty()) {
                    throw new IllegalStateException("采集接口未配置结果表映射，请在数据服务管理中维护服务功能或在数据源连接配置中指定 resultTable：" + endpoint);
                }
                table = catalog.get(0).table();
            }
            targets.add(buildTarget(endpoint, table, str(config.get("incrementalColumn")), catalog));
        }
        return targets;
    }

    private boolean isStatusOnly(Map<String, Object> config, String endpoint) {
        if (Boolean.parseBoolean(String.valueOf(config.get("statusOnly")))) {
            return true;
        }
        return CollectionResultTables.isStatusOnly(endpoint);
    }

    @SuppressWarnings("unchecked")
    private List<TableDef> catalogTables(Map<String, Object> config, String endpoint) {
        List<TableDef> out = new ArrayList<>();
        Object raw = config.get("__catalogTables");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof CollectionServiceActionDTO.ResultTableDef def && StringUtils.hasText(def.getTable())) {
                    out.add(new TableDef(def.getTable(), def.getName(),
                            StringUtils.hasText(def.getIncrementalColumn()) ? def.getIncrementalColumn() : "id"));
                } else if (item instanceof Map<?, ?> m) {
                    Object t = m.get("table");
                    if (t == null || !StringUtils.hasText(String.valueOf(t))) {
                        continue;
                    }
                    Object c = m.get("incrementalColumn");
                    Object n = m.get("name");
                    out.add(new TableDef(String.valueOf(t), n == null ? null : String.valueOf(n),
                            c == null || !StringUtils.hasText(String.valueOf(c)) ? "id" : String.valueOf(c)));
                }
            }
            return out;
        }
        // 兼容旧数据源：仍使用静态结果表映射作为兜底
        for (CollectionResultTables.ResultTableDef def : CollectionResultTables.tablesFor(endpoint)) {
            out.add(new TableDef(def.table(), def.name(), def.incrementalColumn()));
        }
        return out;
    }

    private ResolvedTarget buildTarget(String endpoint, String rawTable, String rawColumn, List<TableDef> catalog) {
        String table = rawTable == null ? "" : rawTable.trim();
        if (!StringUtils.hasText(table) || !IDENT.matcher(table).matches()) {
            throw new IllegalArgumentException("非法结果表名：" + table);
        }
        String column = rawColumn == null ? "" : rawColumn.trim();
        if (!StringUtils.hasText(column)) {
            TableDef def = catalog.stream().filter(t -> t.table().equals(table)).findFirst().orElse(null);
            if (def != null) {
                column = def.incrementalColumn();
            } else {
                CollectionResultTables.ResultTableDef legacy = CollectionResultTables.find(endpoint, table);
                column = legacy != null ? legacy.incrementalColumn() : "id";
            }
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

    private StatusSnapshot readStatus(Map<String, Object> config, List<String> baseUrls, String statusPath) {
        for (String baseUrl : baseUrls) {
            try {
                HttpResult st = get(config, baseUrl, statusPath, Map.of(), 10);
                if (st.status >= 300) {
                    continue;
                }
                JsonNode sroot = parseSafe(st.body);
                if (sroot == null) {
                    continue;
                }
                int code = sroot.has("code") ? sroot.get("code").asInt(-1) : 0;
                if (code != 0) {
                    continue;
                }
                JsonNode data = sroot.get("data");
                if (data == null || !data.isObject()) {
                    continue;
                }
                return new StatusSnapshot(
                        data.path("running").asBoolean(false),
                        text(data.get("last_start")),
                        text(data.get("last_end")),
                        text(data.get("last_error")));
            } catch (Exception ignored) {
                // 当前节点状态查询失败，尝试其他候选节点
            }
        }
        return null;
    }

    private void waitForCompletion(List<String> baseUrls, String statusPath, StatusSnapshot before,
                                   String triggerTime, Map<String, Object> config, boolean adoptedExisting) {
        long timeoutSeconds = longConfig(config.get("waitTimeoutSeconds"), waitTimeoutSeconds);
        long intervalMs = Math.max(200L, longConfig(config.get("pollIntervalSeconds"), pollIntervalSeconds) * 1000L);
        long deadline = System.currentTimeMillis() + Math.max(1L, timeoutSeconds) * 1000L;
        StatusSnapshot last = null;
        int statusFailures = 0;
        while (true) {
            StatusSnapshot s = readStatus(config, baseUrls, statusPath);
            if (s != null) {
                statusFailures = 0;
                last = s;
                boolean changed = before == null
                        || !Objects.equals(before.lastStart(), s.lastStart())
                        || !Objects.equals(before.lastEnd(), s.lastEnd());
                boolean afterTrigger = s.lastStart() != null && s.lastStart().compareTo(triggerTime) >= 0;
                // 触发前已在运行的任务结束时 last_start 仍为旧值，不能当作本次触发完成；
                // 但触发返回“任务进行中”并沿用现有任务时允许以该任务的结束为准
                boolean stale = !adoptedExisting && before != null && s.lastStart() != null
                        && s.lastStart().equals(before.lastStart());
                boolean finished = !s.running() && StringUtils.hasText(s.lastEnd());
                if (finished && (changed || afterTrigger || adoptedExisting) && !stale) {
                    if (StringUtils.hasText(s.lastError())) {
                        throw new IllegalStateException("采集服务任务执行失败：" + s.lastError());
                    }
                    return;
                }
            } else {
                statusFailures++;
                if (statusFailures >= 3) {
                    throw new IllegalStateException("获取采集服务任务状态失败，请检查采集服务节点是否正常运行："
                            + String.join("、", baseUrls) + statusPath);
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
        return request(config, baseUrl, path, params, timeoutSeconds, "GET", "QUERY");
    }

    /**
     * 按数据服务功能配置发起请求：支持 GET/POST/PUT/PATCH/DELETE；
     * 参数位置 QUERY 拼接到查询串，BODY（非 GET）以 JSON 请求体发送。
     */
    private HttpResult request(Map<String, Object> config, String baseUrl, String path,
                               Map<String, String> params, int timeoutSeconds,
                               String methodRaw, String locationRaw) throws Exception {
        String method = StringUtils.hasText(methodRaw) ? methodRaw.trim().toUpperCase(Locale.ROOT) : "GET";
        String location = StringUtils.hasText(locationRaw) ? locationRaw.trim().toUpperCase(Locale.ROOT) : "QUERY";
        boolean bodyMode = !"GET".equals(method) && "BODY".equals(location);
        String url = joinUrl(baseUrl, path);
        Map<String, String> safeParams = params == null ? Map.of() : params;
        if (!bodyMode) {
            String query = buildQuery(safeParams);
            if (StringUtils.hasText(query)) {
                url = url + (url.contains("?") ? "&" : "?") + query;
            }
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
                .timeout(Duration.ofSeconds(timeoutSeconds));
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        if (bodyMode) {
            String body = safeParams.isEmpty() ? "{}" : objectMapper.writeValueAsString(safeParams);
            publisher = HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
            boolean hasContentType = headers.keySet().stream().anyMatch(k -> "content-type".equalsIgnoreCase(k));
            if (!hasContentType) {
                headers.put("Content-Type", "application/json");
            }
        }
        headers.forEach(builder::header);
        builder.method(method, publisher);
        HttpResponse<String> resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new HttpResult(resp.statusCode(), resp.body());
    }

    private List<String> resolveBaseUrls(Map<String, Object> config) {
        List<CollectionServiceNodeService.NodeCandidate> candidates = collectionServiceNodeService.resolveCandidates(
                str(config.get("nodeMode")), str(config.get("baseUrl")));
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalArgumentException("没有可用的采集服务节点，请先在「数据服务管理 → 服务节点」中配置并启用节点");
        }
        List<String> urls = new ArrayList<>();
        for (CollectionServiceNodeService.NodeCandidate candidate : candidates) {
            if (StringUtils.hasText(candidate.baseUrl()) && !urls.contains(candidate.baseUrl())) {
                urls.add(candidate.baseUrl());
            }
        }
        if (urls.isEmpty()) {
            throw new IllegalArgumentException("没有可用的采集服务节点，请先在「数据服务管理 → 服务节点」中配置并启用节点");
        }
        return urls;
    }

    private List<String> preferFirst(List<String> baseUrls, String preferred) {
        List<String> ordered = new ArrayList<>(baseUrls.size());
        if (StringUtils.hasText(preferred) && baseUrls.contains(preferred)) {
            ordered.add(preferred);
        }
        for (String url : baseUrls) {
            if (!ordered.contains(url)) {
                ordered.add(url);
            }
        }
        return ordered;
    }

    /** 采集服务同平台已在运行时返回 code=1，不同提示文案均视为“任务进行中”。 */
    static boolean isAlreadyRunningMessage(String message) {
        if (!StringUtils.hasText(message)) {
            return false;
        }
        String text = message.toLowerCase(Locale.ROOT);
        return text.contains("进行中") || text.contains("重复提交")
                || text.contains("已在运行") || text.contains("already running");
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

    private record TableDef(String table, String name, String incrementalColumn) {
    }

    private record StatusSnapshot(boolean running, String lastStart, String lastEnd, String lastError) {
    }
}
