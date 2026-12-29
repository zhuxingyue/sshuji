package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.SourceAdapter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DB 适配器：JDBC 只读账号 + 自定义 SQL；连通性测试 ≤3s。
 * conn_config: {url, username, password, sql, probeSql}
 */
@Slf4j
@Component
public class DbSourceAdapter implements SourceAdapter {

    @Override
    public String type() {
        return "DB";
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        long start = System.currentTimeMillis();
        try (Connection conn = connect(config)) {
            String probeSql = str(config.getOrDefault("probeSql", "SELECT 1"));
            List<Object> probeParams = paramList(config.get("__sdp_probe_params"));
            try (PreparedStatement ps = conn.prepareStatement(probeSql)) {
                ps.setQueryTimeout(3);
                bindParams(ps, 1, probeParams);
                ps.execute();
            }
            return new ProbeResult(true, System.currentTimeMillis() - start, "连接成功");
        } catch (Exception e) {
            return new ProbeResult(false, System.currentTimeMillis() - start, "连接失败：" + e.getMessage());
        }
    }

    @Override
    public List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows) {
        String sql = resolveSql(config);
        // 去掉结尾分号：增量包裹子查询时 (sql;) 会触发语法错误
        sql = stripTrailingSemicolon(sql);
        // 水位线增量：外层再包一层子查询过滤，避免解析/改写原 SQL
        String watermarkField = str(config.get("watermarkField"));
        String watermarkValue = str(config.get("watermarkValue"));
        boolean hasWatermark = StringUtils.hasText(watermarkField);
        boolean incremental = hasWatermark && StringUtils.hasText(watermarkValue);
        if (hasWatermark) {
            // 按水位字段升序：批次被 maxRows 截断时先拿最早的数据，避免跳行
            sql = "SELECT * FROM (" + sql + ") sdp_delta"
                    + (incremental ? " WHERE sdp_delta." + watermarkField + " > ?" : "")
                    + " ORDER BY sdp_delta." + watermarkField + " ASC";
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Object> sqlParams = paramList(config.get("__sdp_sql_params"));
        try (Connection conn = connect(config);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(60);
            ps.setMaxRows(maxRows);
            int idx = bindParams(ps, 1, sqlParams);
            if (incremental) {
                ps.setString(idx, watermarkValue);
            }
            try (ResultSet rs = ps.executeQuery()) {
                rows = readRows(rs);
            }
        } catch (Exception e) {
            throw new IllegalStateException("DB 采集失败：" + e.getMessage(), e);
        }
        return rows;
    }

    /**
     * 供 Agent 工具接口读取 schema 样例：忽略水位线配置，查询限时 5s，只读少量样例行。
     * 不参与正式采集链路，避免长查询占用采集工作线程。
     */
    public List<Map<String, Object>> sample(Map<String, Object> config, int maxRows) {
        String sql = stripTrailingSemicolon(resolveSql(config));
        List<Object> sqlParams = paramList(config.get("__sdp_sql_params"));
        try (Connection conn = connect(config);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(5);
            ps.setMaxRows(Math.max(1, maxRows));
            bindParams(ps, 1, sqlParams);
            try (ResultSet rs = ps.executeQuery()) {
                return readRows(rs);
            }
        } catch (Exception e) {
            throw new IllegalStateException("DB 样例查询失败：" + e.getMessage(), e);
        }
    }

    /** 模板参数绑定：按顺序 setString，返回下一个可用参数下标。 */
    private int bindParams(PreparedStatement ps, int startIdx, List<Object> params) throws Exception {
        int idx = startIdx;
        for (Object p : params) {
            ps.setString(idx++, p == null ? null : String.valueOf(p));
        }
        return idx;
    }

    private List<Object> paramList(Object raw) {
        List<Object> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                out.add(item);
            }
        }
        return out;
    }

    private String resolveSql(Map<String, Object> config) {
        String sql = str(config.get("sql"));
        if (!StringUtils.hasText(sql)) {
            String table = str(config.get("table"));
            String columns = StringUtils.hasText(str(config.get("columns"))) ? str(config.get("columns")) : "*";
            String where = str(config.get("where"));
            if (!StringUtils.hasText(table)) {
                throw new IllegalArgumentException("DB 数据源需配置 sql 或 table");
            }
            sql = "SELECT " + columns + " FROM " + table + (StringUtils.hasText(where) ? " WHERE " + where : "");
        }
        return sql;
    }

    private List<Map<String, Object>> readRows(ResultSet rs) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        ResultSetMetaData meta = rs.getMetaData();
        int cols = meta.getColumnCount();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= cols; i++) {
                Object v = rs.getObject(i);
                row.put(meta.getColumnLabel(i), normalize(v));
            }
            rows.add(row);
        }
        return rows;
    }

    private String stripTrailingSemicolon(String sql) {
        String s = sql == null ? "" : sql.trim();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    private Object normalize(Object v) {
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime().toString();
        }
        if (v instanceof java.sql.Date d) {
            return d.toLocalDate().toString();
        }
        if (v instanceof java.sql.Time t) {
            return t.toLocalTime().toString();
        }
        if (v instanceof java.time.LocalDateTime ldt) {
            return ldt.toString();
        }
        if (v instanceof byte[] bytes) {
            return java.util.Base64.getEncoder().encodeToString(bytes);
        }
        return v;
    }

    private Connection connect(Map<String, Object> config) throws Exception {
        String url = str(config.get("url"));
        if (!StringUtils.hasText(url)) {
            throw new IllegalArgumentException("DB 数据源缺少 url");
        }
        DriverManager.setLoginTimeout(3);
        return DriverManager.getConnection(url, str(config.get("username")), str(config.get("password")));
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
