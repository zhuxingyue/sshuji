package com.company.sdp.module.result.infrastructure;

import com.company.sdp.common.PageResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结果库访问层（物理独立库，禁止与业务库 JOIN）。
 * 结果查询使用 keyset 游标翻页，禁止深 offset。
 */
@Repository
public class ResultRepository {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    private static final java.util.regex.Pattern TABLE_PATTERN =
            java.util.regex.Pattern.compile("^r_[a-z0-9_]{1,60}$");
    private static final java.util.regex.Pattern COLUMN_PATTERN =
            java.util.regex.Pattern.compile("^[a-z0-9_]{1,64}$");

    public ResultRepository(@Qualifier("resultJdbcTemplate") JdbcTemplate jdbc,
                            @Qualifier("resultNamedJdbcTemplate") NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    public long insertExecLog(String jobId, String demandId, String traceId, String batchNo,
                              LocalDateTime startTime, String execType, String triggerType) {
        return insertExecLog(jobId, demandId, traceId, batchNo, startTime, execType, triggerType,
                null, null, null);
    }

    /** 迭代五 M4.5：执行日志登记数据源来源标识（demand_source_id / source_key / source_id）。 */
    public long insertExecLog(String jobId, String demandId, String traceId, String batchNo,
                              LocalDateTime startTime, String execType, String triggerType,
                              String demandSourceId, String sourceKey, String sourceId) {
        // 列类型为 DATETIME(3)，纳秒部分会被 MySQL 四舍五入，先截到毫秒保证回写比对一致
        LocalDateTime st = startTime.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO job_exec_log(job_id,demand_id,trace_id,batch_no,start_time,exec_status,exec_type,trigger_type,"
                            + "demand_source_id,source_key,source_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, jobId);
            ps.setString(2, demandId);
            ps.setString(3, traceId);
            ps.setString(4, batchNo);
            ps.setTimestamp(5, Timestamp.valueOf(st));
            ps.setString(6, "运行中");
            ps.setString(7, execType);
            ps.setString(8, triggerType);
            ps.setString(9, demandSourceId);
            ps.setString(10, sourceKey);
            ps.setString(11, sourceId);
            return ps;
        }, kh);
        Number key = kh.getKey();
        return key == null ? 0L : key.longValue();
    }

    public long insertSkippedLog(String jobId, String demandId, String traceId, String batchNo,
                                 LocalDateTime startTime, String execType, String triggerType, String reason) {
        return insertSkippedLog(jobId, demandId, traceId, batchNo, startTime, execType, triggerType, reason,
                null, null, null);
    }

    /** 跳过日志同样登记数据源来源标识。 */
    public long insertSkippedLog(String jobId, String demandId, String traceId, String batchNo,
                                 LocalDateTime startTime, String execType, String triggerType, String reason,
                                 String demandSourceId, String sourceKey, String sourceId) {
        LocalDateTime st = startTime.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO job_exec_log(job_id,demand_id,trace_id,batch_no,start_time,end_time,duration,row_count,"
                            + "exec_status,exec_type,trigger_type,error_msg,demand_source_id,source_key,source_id) "
                            + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, jobId);
            ps.setString(2, demandId);
            ps.setString(3, traceId);
            ps.setString(4, batchNo);
            ps.setTimestamp(5, Timestamp.valueOf(st));
            ps.setTimestamp(6, Timestamp.valueOf(st));
            ps.setInt(7, 0);
            ps.setInt(8, 0);
            ps.setString(9, "跳过");
            ps.setString(10, execType == null ? "manual" : execType);
            ps.setString(11, triggerType == null ? "MANUAL" : triggerType);
            ps.setString(12, truncate(reason, 4000));
            ps.setString(13, demandSourceId);
            ps.setString(14, sourceKey);
            ps.setString(15, sourceId);
            return ps;
        }, kh);
        Number key = kh.getKey();
        return key == null ? 0L : key.longValue();
    }

    /** 回写执行链路的阶段耗时（毫秒），供链路追踪耗时分解使用。 */
    public void updateExecStages(long logId, int fetchMs, int transformMs, int writeMs, int qualityMs) {
        jdbc.update("UPDATE job_exec_log SET fetch_ms=?, transform_ms=?, write_ms=?, quality_ms=? WHERE log_id=?",
                fetchMs, transformMs, writeMs, qualityMs, logId);
    }

    public void finishExecLog(long logId, LocalDateTime startTime, LocalDateTime endTime, int rowCount,
                              String status, String errorMsg) {
        // log_id 表级自增唯一；不再用 start_time 做条件（纳秒截断会导致永远匹配 0 行）
        jdbc.update("UPDATE job_exec_log SET end_time=?, duration=?, row_count=?, exec_status=?, error_msg=? "
                        + "WHERE log_id=?",
                Timestamp.valueOf(endTime.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)),
                (int) java.time.Duration.between(startTime, endTime).toMillis(),
                rowCount, status, truncate(errorMsg, 4000), logId);
    }

    public List<Map<String, Object>> runningLogs() {
        return jdbc.queryForList("SELECT log_id, job_id, start_time FROM job_exec_log WHERE exec_status='运行中'");
    }

    /** 将服务重启前遗留的「运行中」日志置为失败，返回实际更新行数。 */
    public int interruptExecLog(long logId, LocalDateTime startTime, LocalDateTime endTime, String errorMsg) {
        long millis = Math.max(0, java.time.Duration.between(startTime, endTime).toMillis());
        int duration = (int) Math.min(Integer.MAX_VALUE, millis);
        return jdbc.update("UPDATE job_exec_log SET end_time=?, duration=?, exec_status='失败', error_msg=? "
                        + "WHERE log_id=? AND exec_status='运行中'",
                Timestamp.valueOf(endTime.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)),
                duration, truncate(errorMsg, 4000), logId);
    }

    public List<Map<String, Object>> pageLogs(String jobId, String demandId, long page, long pageSize) {
        StringBuilder sql = new StringBuilder("SELECT log_id, job_id, demand_id, trace_id, batch_no, start_time, end_time, "
                + "duration, row_count, exec_status, exec_type, trigger_type, error_msg, "
                + "demand_source_id, source_key, source_id FROM job_exec_log WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (StringUtils.hasText(jobId)) {
            sql.append(" AND job_id=:jobId");
            params.addValue("jobId", jobId);
        }
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id=:demandId");
            params.addValue("demandId", demandId);
        }
        long offset = Math.max(0, (page - 1) * pageSize);
        sql.append(" ORDER BY start_time DESC LIMIT ").append(pageSize).append(" OFFSET ").append(offset);
        List<Map<String, Object>> rows = named.queryForList(sql.toString(), params);
        return rows;
    }

    public long countLogs(String jobId, String demandId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(1) FROM job_exec_log WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (StringUtils.hasText(jobId)) {
            sql.append(" AND job_id=:jobId");
            params.addValue("jobId", jobId);
        }
        if (StringUtils.hasText(demandId)) {
            sql.append(" AND demand_id=:demandId");
            params.addValue("demandId", demandId);
        }
        Long c = named.queryForObject(sql.toString(), params, Long.class);
        return c == null ? 0 : c;
    }

    public Map<String, Object> latestLog(String jobId) {
        List<Map<String, Object>> list = jdbc.queryForList(
                "SELECT log_id, job_id, demand_id, trace_id, batch_no, start_time, exec_status, row_count, error_msg, exec_type, "
                        + "demand_source_id, source_key, source_id "
                        + "FROM job_exec_log WHERE job_id=? ORDER BY start_time DESC LIMIT 1", jobId);
        return list.isEmpty() ? null : list.get(0);
    }

    public Map<String, Object> latestSuccessfulLog(String jobId) {
        List<Map<String, Object>> list = jdbc.queryForList(
                "SELECT log_id, start_time, exec_status FROM job_exec_log WHERE job_id=? AND exec_status='成功' "
                        + "ORDER BY start_time DESC LIMIT 1", jobId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 按需求分表写入：每个需求一张物理结果表（表名由 ResultTableService 规则生成并校验）。
     * rows 中同时包含系统列与业务列（键为物理列名）。
     */
    public void insertResults(String tableName, List<String> dataColumns, List<Map<String, Object>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        String table = qualifyTable(tableName);
        StringBuilder cols = new StringBuilder("job_id,batch_no,trace_id,watermark,collect_time,data_md5,row_status");
        StringBuilder marks = new StringBuilder("?,?,?,?,?,?,?");
        for (String c : dataColumns) {
            cols.append(",`").append(qualifyColumn(c)).append('`');
            marks.append(",?");
        }
        String sql = "INSERT INTO `" + table + "`(" + cols + ") VALUES(" + marks + ")";
        List<Object[]> argsList = rows.stream().map(r -> {
            List<Object> args = new ArrayList<>();
            args.add(r.get("job_id"));
            args.add(r.get("batch_no"));
            args.add(r.get("trace_id"));
            args.add(r.get("watermark"));
            args.add(Timestamp.valueOf((LocalDateTime) r.get("collect_time")));
            args.add(r.get("data_md5"));
            args.add(r.get("row_status"));
            for (String c : dataColumns) {
                args.add(r.get(c));
            }
            return args.toArray();
        }).toList();
        // 分片批量写入：单次执行多轮排空时避免超长多值 SQL / 大事务
        int chunk = 500;
        for (int i = 0; i < argsList.size(); i += chunk) {
            jdbc.batchUpdate(sql, argsList.subList(i, Math.min(i + chunk, argsList.size())));
        }
    }

    public PageResult<Map<String, Object>> pageResults(String demandId, String tableName, LocalDateTime start,
                                                       LocalDateTime end, LocalDateTime lastTime, Long lastId,
                                                       int pageSize) {
        StringBuilder sql = new StringBuilder("SELECT * FROM `" + qualifyTable(tableName) + "` WHERE 1=1");
        List<Object> args = new ArrayList<>();
        appendTimeRange(sql, args, start, end);
        appendIsolatedFilter(sql, args, demandId);
        if (lastTime != null) {
            sql.append(" AND (collect_time < ? OR (collect_time = ? AND result_id < ?))");
            args.add(Timestamp.valueOf(lastTime));
            args.add(Timestamp.valueOf(lastTime));
            args.add(lastId == null ? Long.MAX_VALUE : lastId);
        }
        sql.append(" ORDER BY collect_time DESC, result_id DESC LIMIT ?");
        args.add(pageSize);
        List<Map<String, Object>> list = jdbc.queryForList(sql.toString(), args.toArray());
        long total = countResults(demandId, tableName, start, end);
        return PageResult.of(list, total, 1, pageSize);
    }

    public Map<String, Object> findResult(String tableName, long resultId) {
        List<Map<String, Object>> list = jdbc.queryForList(
                "SELECT * FROM `" + qualifyTable(tableName) + "` WHERE result_id=? LIMIT 1", resultId);
        return list.isEmpty() ? null : list.get(0);
    }

    public long countResults(String demandId, String tableName, LocalDateTime start, LocalDateTime end) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(1) FROM `" + qualifyTable(tableName) + "` WHERE 1=1");
        List<Object> args = new ArrayList<>();
        appendTimeRange(sql, args, start, end);
        appendIsolatedFilter(sql, args, demandId);
        Long c = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return c == null ? 0 : c;
    }

    public List<Map<String, Object>> exportRows(String demandId, String tableName, LocalDateTime start,
                                                LocalDateTime end, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM `" + qualifyTable(tableName) + "` WHERE 1=1");
        List<Object> args = new ArrayList<>();
        appendTimeRange(sql, args, start, end);
        appendIsolatedFilter(sql, args, demandId);
        sql.append(" ORDER BY collect_time DESC LIMIT ?");
        args.add(limit);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    public void insertQualityResult(String demandId, String jobId, String batchNo, int total, int pass, int fail,
                                    java.math.BigDecimal score, boolean passed) {
        jdbc.update("INSERT INTO quality_result(demand_id,job_id,batch_no,total_count,pass_count,fail_count,score,"
                        + "batch_passed,check_time) VALUES(?,?,?,?,?,?,?,?,?)",
                demandId, jobId, batchNo, total, pass, fail, score, passed ? 1 : 0,
                Timestamp.valueOf(LocalDateTime.now()));
    }

    public List<Map<String, Object>> latestQuality(String demandId) {
        return jdbc.queryForList("SELECT qr_id, demand_id, job_id, batch_no, total_count, pass_count, fail_count, "
                + "score, batch_passed, check_time FROM quality_result WHERE demand_id=? "
                + "ORDER BY check_time DESC LIMIT 20", demandId);
    }

    public long countToday(String tableName) {
        Long c = jdbc.queryForObject("SELECT COUNT(1) FROM `" + qualifyTable(tableName)
                + "` WHERE collect_time >= CURDATE()", Long.class);
        return c == null ? 0 : c;
    }

    /** 单张结果表近 N 天采集量（工作台趋势在服务层合并）。 */
    public List<Map<String, Object>> dailyTrend(String tableName, int days) {
        int span = Math.min(Math.max(days, 1), 30);
        return jdbc.queryForList("SELECT DATE_FORMAT(collect_time, '%Y-%m-%d') AS day, COUNT(1) AS total "
                + "FROM `" + qualifyTable(tableName) + "` WHERE collect_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY) "
                + "GROUP BY day ORDER BY day", span);
    }

    public long jobRuns() {
        Long c = jdbc.queryForObject("SELECT COUNT(1) FROM job_exec_log", Long.class);
        return c == null ? 0 : c;
    }

    public long failedRuns() {
        Long c = jdbc.queryForObject("SELECT COUNT(1) FROM job_exec_log WHERE exec_status='失败'", Long.class);
        return c == null ? 0 : c;
    }

    // ==================== 迭代二：质量治理 / 运行看板 / 链路追踪 ====================

    public PageResult<Map<String, Object>> pageQuality(long page, long pageSize, String demandId, String filter) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(demandId)) {
            where.append(" AND demand_id=?");
            args.add(demandId);
        }
        if ("通过".equals(filter)) {
            where.append(" AND batch_passed=1 AND isolate_status='正常'");
        } else if ("未通过".equals(filter)) {
            where.append(" AND batch_passed=0 AND isolate_status<>'已隔离'");
        } else if ("已隔离".equals(filter)) {
            where.append(" AND isolate_status='已隔离'");
        }
        Long total = jdbc.queryForObject("SELECT COUNT(1) FROM quality_result" + where, Long.class, args.toArray());
        List<Object> qargs = new ArrayList<>(args);
        qargs.add(pageSize);
        qargs.add(Math.max(0, (page - 1) * pageSize));
        List<Map<String, Object>> list = jdbc.queryForList("SELECT qr_id AS qrId, demand_id AS demandId, job_id AS jobId, batch_no AS batchNo, "
                + "total_count AS totalCount, pass_count AS passCount, fail_count AS failCount, score, "
                + "batch_passed AS batchPassed, isolate_status AS isolateStatus, recomputed_at AS recomputedAt, "
                + "rule_detail AS ruleDetail, check_time AS checkTime FROM quality_result" + where
                + " ORDER BY check_time DESC, qr_id DESC LIMIT ? OFFSET ?", qargs.toArray());
        return PageResult.of(list, total == null ? 0 : total, page, pageSize);
    }

    public Map<String, Object> qualitySummary() {
        return jdbc.queryForMap("SELECT COUNT(1) AS totalBatches, "
                + "COALESCE(SUM(CASE WHEN batch_passed=1 THEN 1 ELSE 0 END),0) AS passedBatches, "
                + "COALESCE(SUM(CASE WHEN batch_passed=0 THEN 1 ELSE 0 END),0) AS failedBatches, "
                + "COALESCE(SUM(CASE WHEN isolate_status='已隔离' THEN 1 ELSE 0 END),0) AS isolatedBatches, "
                + "COALESCE(ROUND(AVG(score),2),0) AS avgScore, "
                + "COALESCE(SUM(CASE WHEN check_time >= CURDATE() THEN 1 ELSE 0 END),0) AS todayBatches "
                + "FROM quality_result");
    }

    public List<Map<String, Object>> qualityTrend(int days) {
        int span = Math.min(Math.max(days, 1), 90);
        return jdbc.queryForList("SELECT DATE_FORMAT(check_time, '%Y-%m-%d') AS day, COUNT(1) AS total, "
                + "COALESCE(SUM(CASE WHEN batch_passed=1 THEN 1 ELSE 0 END),0) AS passed, "
                + "COALESCE(ROUND(AVG(score),2),0) AS avgScore FROM quality_result "
                + "WHERE check_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY) GROUP BY day ORDER BY day", span);
    }

    public List<Map<String, Object>> failedQualityByDemand(int limit) {
        return jdbc.queryForList("SELECT demand_id AS demandId, COUNT(1) AS failedCount, "
                + "COALESCE(ROUND(AVG(score),2),0) AS avgScore FROM quality_result WHERE batch_passed=0 "
                + "GROUP BY demand_id ORDER BY failedCount DESC LIMIT ?", Math.min(Math.max(limit, 1), 50));
    }

    public List<Map<String, Object>> recentQuality(int limit) {
        return jdbc.queryForList("SELECT qr_id AS qrId, demand_id AS demandId, job_id AS jobId, batch_no AS batchNo, "
                + "total_count AS totalCount, pass_count AS passCount, fail_count AS failCount, score, "
                + "batch_passed AS batchPassed, isolate_status AS isolateStatus, recomputed_at AS recomputedAt, "
                + "rule_detail AS ruleDetail, check_time AS checkTime FROM quality_result "
                + "ORDER BY check_time DESC, qr_id DESC LIMIT ?", Math.min(Math.max(limit, 1), 200));
    }

    public Map<String, Object> qualityBatch(String demandId, String batchNo) {
        List<Map<String, Object>> list = jdbc.queryForList("SELECT qr_id AS qrId, demand_id AS demandId, job_id AS jobId, "
                + "batch_no AS batchNo, total_count AS totalCount, pass_count AS passCount, fail_count AS failCount, score, "
                + "batch_passed AS batchPassed, isolate_status AS isolateStatus, recomputed_at AS recomputedAt, "
                + "rule_detail AS ruleDetail, check_time AS checkTime FROM quality_result "
                + "WHERE demand_id=? AND batch_no=? ORDER BY check_time DESC LIMIT 1", demandId, batchNo);
        return list.isEmpty() ? null : list.get(0);
    }

    public void saveRecomputedQuality(String demandId, String jobId, String batchNo, int total, int pass, int fail,
                                      java.math.BigDecimal score, boolean passed, String ruleDetailJson) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        int updated = jdbc.update("UPDATE quality_result SET total_count=?, pass_count=?, fail_count=?, score=?, "
                        + "batch_passed=?, recomputed_at=?, rule_detail=? WHERE demand_id=? AND batch_no=?",
                total, pass, fail, score, passed ? 1 : 0, now, ruleDetailJson, demandId, batchNo);
        if (updated == 0) {
            jdbc.update("INSERT INTO quality_result(demand_id,job_id,batch_no,total_count,pass_count,fail_count,score,"
                            + "batch_passed,isolate_status,recomputed_at,rule_detail,check_time) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                    demandId, jobId == null ? "" : jobId, batchNo, total, pass, fail, score, passed ? 1 : 0,
                    "正常", now, ruleDetailJson, now);
        }
    }

    public int updateIsolateStatus(String demandId, String batchNo, String isolateStatus) {
        return jdbc.update("UPDATE quality_result SET isolate_status=? WHERE demand_id=? AND batch_no=?",
                isolateStatus, demandId, batchNo);
    }

    /** 需求下已隔离的批次号（结果查询与导出据此排除数据）。 */
    public List<String> isolatedBatchNos(String demandId) {
        if (!StringUtils.hasText(demandId)) {
            return List.of();
        }
        return jdbc.queryForList("SELECT DISTINCT batch_no FROM quality_result "
                + "WHERE demand_id=? AND isolate_status='已隔离' AND batch_no IS NOT NULL", String.class, demandId);
    }

    /** 指定批次是否已被质量治理隔离（结果详情访问校验）。 */
    public boolean isBatchIsolated(String demandId, String batchNo) {
        if (!StringUtils.hasText(demandId) || !StringUtils.hasText(batchNo)) {
            return false;
        }
        Integer count = jdbc.queryForObject("SELECT COUNT(1) FROM quality_result "
                + "WHERE demand_id=? AND batch_no=? AND isolate_status='已隔离'", Integer.class, demandId, batchNo);
        return count != null && count > 0;
    }

    /** 各需求已隔离批次数（结果表清单提示用）：demandId → 隔离批次数。 */
    public Map<String, Integer> isolatedBatchCountByDemand() {
        Map<String, Integer> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT demand_id AS demandId, "
                + "COUNT(DISTINCT batch_no) AS isolatedCount FROM quality_result "
                + "WHERE isolate_status='已隔离' AND batch_no IS NOT NULL GROUP BY demand_id");
        for (Map<String, Object> row : rows) {
            Object demandId = row.get("demandId");
            Object count = row.get("isolatedCount");
            if (demandId != null && count instanceof Number n) {
                out.put(String.valueOf(demandId), n.intValue());
            }
        }
        return out;
    }

    /** 单张结果表按批次统计行数与正常行数（质量复算）。 */
    public Map<String, Object> batchRowStats(String tableName, String batchNo) {
        return jdbc.queryForMap("SELECT COUNT(1) AS total, "
                + "COALESCE(SUM(CASE WHEN row_status='正常' THEN 1 ELSE 0 END),0) AS passCount "
                + "FROM `" + qualifyTable(tableName) + "` WHERE batch_no=?", batchNo);
    }

    public PageResult<Map<String, Object>> pageTraces(String jobId, String demandId, String status, String traceId,
                                                      long page, long pageSize) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(jobId)) {
            where.append(" AND job_id=?");
            args.add(jobId);
        }
        if (StringUtils.hasText(demandId)) {
            where.append(" AND demand_id=?");
            args.add(demandId);
        }
        if (StringUtils.hasText(status)) {
            where.append(" AND exec_status=?");
            args.add(status);
        }
        if (StringUtils.hasText(traceId)) {
            where.append(" AND trace_id=?");
            args.add(traceId);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(1) FROM job_exec_log" + where, Long.class, args.toArray());
        List<Object> qargs = new ArrayList<>(args);
        qargs.add(pageSize);
        qargs.add(Math.max(0, (page - 1) * pageSize));
        List<Map<String, Object>> list = jdbc.queryForList("SELECT log_id AS logId, job_id AS jobId, demand_id AS demandId, "
                + "trace_id AS traceId, batch_no AS batchNo, start_time AS startTime, end_time AS endTime, "
                + "duration, row_count AS rowCount, exec_status AS execStatus, exec_type AS execType, "
                + "trigger_type AS triggerType, error_msg AS errorMsg, fetch_ms AS fetchMs, transform_ms AS transformMs, "
                + "write_ms AS writeMs, quality_ms AS qualityMs, demand_source_id AS demandSourceId, "
                + "source_key AS sourceKey, source_id AS sourceId FROM job_exec_log" + where
                + " ORDER BY start_time DESC, log_id DESC LIMIT ? OFFSET ?", qargs.toArray());
        return PageResult.of(list, total == null ? 0 : total, page, pageSize);
    }

    public Map<String, Object> findTrace(String traceId) {
        List<Map<String, Object>> list = jdbc.queryForList("SELECT log_id AS logId, job_id AS jobId, demand_id AS demandId, "
                + "trace_id AS traceId, batch_no AS batchNo, start_time AS startTime, end_time AS endTime, "
                + "duration, row_count AS rowCount, exec_status AS execStatus, exec_type AS execType, "
                + "trigger_type AS triggerType, error_msg AS errorMsg, fetch_ms AS fetchMs, transform_ms AS transformMs, "
                + "write_ms AS writeMs, quality_ms AS qualityMs, demand_source_id AS demandSourceId, "
                + "source_key AS sourceKey, source_id AS sourceId FROM job_exec_log "
                + "WHERE trace_id=? ORDER BY start_time DESC LIMIT 1", traceId);
        return list.isEmpty() ? null : list.get(0);
    }

    public Map<String, Object> qualityByBatch(String demandId, String batchNo) {
        return qualityBatch(demandId, batchNo);
    }

    public Map<String, Object> execOverview() {
        return jdbc.queryForMap("SELECT COUNT(1) AS totalRuns, "
                + "COALESCE(SUM(CASE WHEN exec_status='成功' THEN 1 ELSE 0 END),0) AS successRuns, "
                + "COALESCE(SUM(CASE WHEN exec_status='失败' THEN 1 ELSE 0 END),0) AS failedRuns, "
                + "COALESCE(SUM(CASE WHEN exec_status='运行中' THEN 1 ELSE 0 END),0) AS runningRuns, "
                + "COALESCE(SUM(CASE WHEN exec_status='跳过' THEN 1 ELSE 0 END),0) AS skippedRuns, "
                + "COALESCE(SUM(CASE WHEN start_time >= CURDATE() THEN 1 ELSE 0 END),0) AS todayRuns, "
                + "COALESCE(SUM(CASE WHEN start_time >= CURDATE() AND exec_status='成功' THEN 1 ELSE 0 END),0) AS todaySuccess, "
                + "COALESCE(ROUND(AVG(duration),0),0) AS avgDuration FROM job_exec_log");
    }

    public Map<String, Object> jobAvgDuration(String jobId) {
        List<Map<String, Object>> list = jdbc.queryForList("SELECT COALESCE(ROUND(AVG(duration),0),0) AS avgDuration "
                + "FROM (SELECT duration FROM job_exec_log WHERE job_id=? AND duration IS NOT NULL "
                + "ORDER BY start_time DESC LIMIT 20) t", jobId);
        return list.isEmpty() ? Map.of("avgDuration", 0) : list.get(0);
    }

    private void appendTimeRange(StringBuilder sql, List<Object> args, LocalDateTime start, LocalDateTime end) {
        if (start != null) {
            sql.append(" AND collect_time >= ?");
            args.add(Timestamp.valueOf(start));
        }
        if (end != null) {
            sql.append(" AND collect_time <= ?");
            args.add(Timestamp.valueOf(end));
        }
    }

    /**
     * 质量隔离过滤：已隔离批次（quality_result.isolate_status='已隔离'）的数据不参与结果查询与导出。
     * 子查询限定 batch_no 非空，避免 NOT IN 遇 NULL 导致整表被误排除。
     */
    private void appendIsolatedFilter(StringBuilder sql, List<Object> args, String demandId) {
        if (!StringUtils.hasText(demandId)) {
            return;
        }
        sql.append(" AND batch_no NOT IN (SELECT batch_no FROM quality_result "
                + "WHERE demand_id=? AND isolate_status='已隔离' AND batch_no IS NOT NULL)");
        args.add(demandId);
    }

    /** 表名/列名白名单校验：只能来自规则生成或 meta 记录的标识符，拼接 SQL 前强制校验。 */
    private String qualifyTable(String table) {
        if (table == null || !TABLE_PATTERN.matcher(table).matches()) {
            throw new IllegalStateException("非法结果表名：" + table);
        }
        return table;
    }

    private String qualifyColumn(String column) {
        if (column == null || !COLUMN_PATTERN.matcher(column).matches()) {
            throw new IllegalStateException("非法结果列名：" + column);
        }
        return column;
    }

    private String truncate(String s, int len) {
        return s == null || s.length() <= len ? s : s.substring(0, len);
    }
}
