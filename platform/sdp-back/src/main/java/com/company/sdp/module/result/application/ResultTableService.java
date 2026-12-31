package com.company.sdp.module.result.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.mapper.ResultTableMetaMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 需求 ↔ 采集结果表 1:1 管理：规则建表、字段补列、按月分区维护、历史回填。
 *
 * 表名规则：r_ + demandId 小写（非 [a-z0-9_] 转下划线），需求里填写的「采集结果表名」只作为描述记录。
 * 列名规则：物理列取源字段 sourceField（与下游/源表列名保持一致），合法（字母/下划线开头，长度 ≤ 40）则小写直用，
 * 否则用 f1、f2… 占位；与系统列或其他列重名时加后缀。列注释取业务含义（为空时回退目标字段）。
 * 补全源字段导致物理列名变化时执行列迁移（CHANGE COLUMN 原地改名，保留数据与注释）。
 */
@Slf4j
@Service
public class ResultTableService {

    private static final Pattern TABLE_PATTERN = Pattern.compile("^r_[a-z0-9_]{1,60}$");
    private static final Pattern FIELD_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,40}$");
    private static final Pattern SAFE_COLUMN_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,63}$");
    /** MySQL 列注释上限 1024 字符，这里保守截断到 255（与业务含义字段长度一致）。 */
    private static final int COMMENT_MAX = 255;
    private static final DateTimeFormatter PART_SUFFIX = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter BOUNDARY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Set<String> RESERVED = Set.of(
            "result_id", "job_id", "batch_no", "trace_id", "watermark", "collect_time",
            "data_md5", "row_status", "create_time", "status", "table_name", "meta_id", "demand_id");

    private final ResultTableMetaMapper metaMapper;
    private final JdbcTemplate resultJdbc;
    private final ObjectMapper objectMapper;

    public ResultTableService(ResultTableMetaMapper metaMapper,
                              @Qualifier("resultJdbcTemplate") JdbcTemplate resultJdbc,
                              ObjectMapper objectMapper) {
        this.metaMapper = metaMapper;
        this.resultJdbc = resultJdbc;
        this.objectMapper = objectMapper;
    }

    /** 列定义（resultField 为业务字段名，column 为物理列名，bizMeaning 为物理列注释）。 */
    public record ColumnDef(String resultField, String column, String dataType, String bizMeaning) {
    }

    public static String tableNameOf(String demandId) {
        return tableNameOf(demandId, "");
    }

    /** 物理表名：默认表 r_<demandId>；子表 r_<demandId>_<tableKey>（总长 ≤ 62）。 */
    public static String tableNameOf(String demandId, String tableKey) {
        String safe = demandId == null ? "" : demandId.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        String base = "r_" + safe;
        String key = normalizeTableKey(tableKey);
        if (key.isEmpty()) {
            return base;
        }
        String suffix = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        String name = base + "_" + suffix;
        return name.length() > 62 ? name.substring(0, 62) : name;
    }

    /** 元数据主键：默认表 = demandId；子表 = demandId__tableKey。 */
    public static String metaIdOf(String demandId, String tableKey) {
        String key = normalizeTableKey(tableKey);
        String id = key.isEmpty() ? demandId : demandId + "__" + key;
        return id != null && id.length() > 64 ? id.substring(0, 64) : id;
    }

    public static String normalizeTableKey(String tableKey) {
        return tableKey == null ? "" : tableKey.trim();
    }

    /** 描述名：需求填写的结果表名（默认取需求名）；子表追加「·tableKey」。 */
    public static String displayNameOf(String base, String demandName, String tableKey) {
        String display = StringUtils.hasText(base) ? base.trim()
                : (StringUtils.hasText(demandName) ? demandName.trim() : "采集结果表");
        String key = normalizeTableKey(tableKey);
        if (!key.isEmpty()) {
            display = display + "·" + key;
        }
        return display.length() > 128 ? display.substring(0, 128) : display;
    }

    public ResultTableMeta get(String demandId) {
        return get(demandId, "");
    }

    public ResultTableMeta get(String demandId, String tableKey) {
        return StringUtils.hasText(demandId) ? metaMapper.selectById(metaIdOf(demandId, tableKey)) : null;
    }

    public List<ResultTableMeta> listByDemand(String demandId) {
        if (!StringUtils.hasText(demandId)) {
            return List.of();
        }
        return metaMapper.selectList(new LambdaQueryWrapper<ResultTableMeta>()
                .eq(ResultTableMeta::getDemandId, demandId)
                .orderByAsc(ResultTableMeta::getTableKey));
    }

    /** 删除无数据的结果表及元数据（技术映射调整所属结果表时清理旧空表）。 */
    public void discardEmptyTable(String demandId, String tableKey) {
        String key = normalizeTableKey(tableKey);
        ResultTableMeta meta = metaMapper.selectById(metaIdOf(demandId, key));
        if (meta == null) {
            return;
        }
        if (meta.getRowCount() != null && meta.getRowCount() > 0) {
            return;
        }
        resultJdbc.execute("DROP TABLE IF EXISTS `" + validate(meta.getTableName()) + "`");
        metaMapper.deleteById(meta.getMetaId());
        log.info("清理无数据结果表 demandId={} tableKey={} table={}",
                demandId, key.isEmpty() ? "默认" : key, meta.getTableName());
    }

    public List<ResultTableMeta> listAll() {
        return metaMapper.selectList(new LambdaQueryWrapper<ResultTableMeta>()
                .orderByDesc(ResultTableMeta::getUpdateTime));
    }

    /**
     * 幂等建表（默认表）：不存在则建表 + 历史数据回填；存在则补齐缺失列并刷新列映射。
     */
    public ResultTableMeta ensureTable(String demandId, String displayName, List<DemandApi.Mapping> mappings) {
        return ensureTable(demandId, "", null, displayName, mappings);
    }

    /**
     * 幂等建表（支持多结果表）：按 (demandId, tableKey) 独立建表/补列；
     * 仅默认表（tableKey 为空）首次建表时做旧宽表历史回填。
     */
    public ResultTableMeta ensureTable(String demandId, String tableKey, String sourceTable,
                                       String displayName, List<DemandApi.Mapping> mappings) {
        String key = normalizeTableKey(tableKey);
        String metaId = metaIdOf(demandId, key);
        List<ColumnDef> columns = columnsOf(mappings);
        String table = tableNameOf(demandId, key);
        ResultTableMeta meta = metaMapper.selectById(metaId);
        boolean created = false;
        if (meta == null) {
            createTable(table, columns);
            meta = new ResultTableMeta();
            meta.setMetaId(metaId);
            meta.setDemandId(demandId);
            meta.setTableKey(key);
            meta.setSourceTable(sourceTable);
            meta.setTableName(table);
            meta.setDisplayName(displayName);
            meta.setColumnMapping(writeJson(columns));
            meta.setRowCount(0L);
            meta.setStatus("启用");
            meta.setCreateTime(LocalDateTime.now());
            meta.setUpdateTime(LocalDateTime.now());
            metaMapper.insert(meta);
            created = true;
            log.info("创建采集结果表 demandId={} tableKey={} table={} columns={}",
                    demandId, key.isEmpty() ? "默认" : key, table, columns.size());
        } else {
            // 物理列名（小写）→ 现有列注释
            Map<String, String> existing = existingColumns(meta.getTableName());
            List<ColumnDef> previous = columnsOfMeta(meta);
            Map<String, ColumnDef> previousByField = new LinkedHashMap<>();
            for (ColumnDef c : previous) {
                previousByField.putIfAbsent(c.resultField(), c);
            }
            // 1) 列迁移：同一目标字段的物理列名变化（补全/调整源字段）时原地改名，保留数据与注释
            int renamed = 0;
            for (ColumnDef c : columns) {
                ColumnDef old = previousByField.get(c.resultField());
                if (old == null || !StringUtils.hasText(old.column())) {
                    continue;
                }
                String oldColumn = old.column().toLowerCase(Locale.ROOT);
                if (oldColumn.equals(c.column()) || !existing.containsKey(oldColumn)) {
                    continue;
                }
                if (!existing.containsKey(c.column())) {
                    executeDdl("ALTER TABLE `" + validate(meta.getTableName()) + "` CHANGE COLUMN `"
                            + safeColumn(old.column()) + "` `" + c.column() + "` TEXT NULL COMMENT '"
                            + commentOf(c) + "'");
                    existing.remove(oldColumn);
                    existing.put(c.column(), commentOf(c));
                    renamed++;
                } else if (isColumnEmpty(meta.getTableName(), old.column())) {
                    // 新旧列并存且旧列无数据：新列接管映射，删除旧列避免残留孤儿列
                    executeDdl("ALTER TABLE `" + validate(meta.getTableName()) + "` DROP COLUMN `"
                            + safeColumn(old.column()) + "`");
                    existing.remove(oldColumn);
                    renamed++;
                } else {
                    log.warn("结果表列迁移跳过（旧列仍有数据，保留旧列）table={} old={} new={}",
                            meta.getTableName(), old.column(), c.column());
                }
            }
            // 2) 补齐缺失列 + 刷新列注释
            List<ColumnDef> added = new ArrayList<>();
            int commented = 0;
            for (ColumnDef c : columns) {
                String comment = commentOf(c);
                if (!existing.containsKey(c.column())) {
                    executeDdl("ALTER TABLE `" + validate(meta.getTableName()) + "` ADD COLUMN `"
                            + c.column() + "` TEXT NULL COMMENT '" + comment + "'");
                    added.add(c);
                } else if (!Objects.equals(comment, existing.get(c.column()))) {
                    executeDdl("ALTER TABLE `" + validate(meta.getTableName()) + "` MODIFY COLUMN `"
                            + c.column() + "` TEXT NULL COMMENT '" + comment + "'");
                    commented++;
                }
            }
            boolean changed = false;
            if (renamed > 0) {
                log.info("结果表列迁移 demandId={} tableKey={} table={} renamed={}",
                        demandId, key.isEmpty() ? "默认" : key, meta.getTableName(), renamed);
                changed = true;
            }
            if (!added.isEmpty()) {
                log.info("结果表补列 demandId={} tableKey={} table={} added={}",
                        demandId, key.isEmpty() ? "默认" : key, meta.getTableName(), added.size());
                changed = true;
            }
            if (commented > 0) {
                log.info("结果表刷新列注释 demandId={} tableKey={} table={} columns={}",
                        demandId, key.isEmpty() ? "默认" : key, meta.getTableName(), commented);
            }
            if (StringUtils.hasText(displayName) && !displayName.equals(meta.getDisplayName())) {
                meta.setDisplayName(displayName);
                changed = true;
            }
            if (sourceTable != null && !sourceTable.equals(meta.getSourceTable())) {
                meta.setSourceTable(sourceTable);
                changed = true;
            }
            if (!key.equals(normalizeTableKey(meta.getTableKey()))) {
                meta.setTableKey(key);
                changed = true;
            }
            String mappingJson = writeJson(columns);
            if (!mappingJson.equals(meta.getColumnMapping())) {
                meta.setColumnMapping(mappingJson);
                changed = true;
            }
            if (changed) {
                meta.setUpdateTime(LocalDateTime.now());
                metaMapper.updateById(meta);
            }
        }
        ensurePartitions(meta.getTableName());
        if (created && key.isEmpty()) {
            backfill(demandId, meta);
        }
        return meta;
    }

    /** 采集完成后回写累计行数与最近批次（累加，不覆盖）。 */
    public void touch(ResultTableMeta meta, String batchNo, LocalDateTime collectTime, int rows) {
        ResultTableMeta update = new ResultTableMeta();
        update.setMetaId(meta.getMetaId());
        update.setRowCount((meta.getRowCount() == null ? 0L : meta.getRowCount()) + rows);
        update.setLastBatch(batchNo);
        update.setLastCollectTime(collectTime);
        update.setUpdateTime(LocalDateTime.now());
        metaMapper.updateById(update);
        meta.setRowCount(update.getRowCount());
        meta.setLastBatch(batchNo);
        meta.setLastCollectTime(collectTime);
    }

    public List<ColumnDef> columnsOfMeta(ResultTableMeta meta) {
        if (meta == null || !StringUtils.hasText(meta.getColumnMapping())) {
            return List.of();
        }
        try {
            return objectMapper.readValue(meta.getColumnMapping(), new TypeReference<List<ColumnDef>>() {
            });
        } catch (Exception e) {
            log.warn("结果表列映射解析失败 table={}", meta.getTableName(), e);
            return List.of();
        }
    }

    /** 列名规则：物理列取源字段（与下游保持一致），合法字段名小写直用；否则 f1、f2…；重名/与系统列冲突时追加后缀。 */
    public List<ColumnDef> columnsOf(List<DemandApi.Mapping> mappings) {
        List<ColumnDef> list = new ArrayList<>();
        Set<String> used = new HashSet<>(RESERVED);
        int i = 0;
        for (DemandApi.Mapping m : mappings) {
            i++;
            String base = columnOf(m.sourceField(), i);
            String col = base;
            int n = 2;
            while (!used.add(col)) {
                String prefix = base.length() > 32 ? base.substring(0, 32) : base;
                col = prefix + "_" + n++;
            }
            list.add(new ColumnDef(m.resultField(), col, m.dataType(), m.bizMeaning()));
        }
        return list;
    }

    private String columnOf(String sourceField, int index) {
        String s = sourceField == null ? "" : sourceField.trim();
        if (FIELD_PATTERN.matcher(s).matches()) {
            String c = s.toLowerCase(Locale.ROOT);
            if (!RESERVED.contains(c)) {
                return c;
            }
        }
        return "f" + index;
    }

    /** 物理列注释：业务含义优先，为空回退目标字段；截断并转义后可直接拼入 DDL。 */
    private String commentOf(ColumnDef c) {
        String raw = StringUtils.hasText(c.bizMeaning()) ? c.bizMeaning().trim() : c.resultField();
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        String text = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (text.length() > COMMENT_MAX) {
            text = text.substring(0, COMMENT_MAX);
        }
        return text.replace("\\", "\\\\").replace("'", "''");
    }

    private String safeColumn(String column) {
        if (column == null || !SAFE_COLUMN_PATTERN.matcher(column).matches()) {
            throw new IllegalStateException("非法结果表列名：" + column);
        }
        return column;
    }

    /** 旧列是否无数据（用于新旧列并存时判断能否删除旧列）。 */
    private boolean isColumnEmpty(String table, String column) {
        List<Integer> hit = resultJdbc.query(
                "SELECT 1 FROM `" + validate(table) + "` WHERE `" + safeColumn(column) + "` IS NOT NULL LIMIT 1",
                (rs, rowNum) -> 1);
        return hit.isEmpty();
    }

    private void createTable(String table, List<ColumnDef> columns) {
        StringBuilder ddl = new StringBuilder("CREATE TABLE IF NOT EXISTS `").append(validate(table)).append("` (")
                .append("result_id BIGINT NOT NULL AUTO_INCREMENT,")
                .append("job_id VARCHAR(32) NOT NULL,")
                .append("batch_no VARCHAR(32) NOT NULL,")
                .append("trace_id VARCHAR(64) DEFAULT NULL,")
                .append("watermark VARCHAR(128) DEFAULT NULL,")
                .append("collect_time DATETIME(3) NOT NULL COMMENT '采集时间，分区键',")
                .append("data_md5 CHAR(32) NOT NULL,")
                .append("row_status VARCHAR(16) NOT NULL DEFAULT '正常',")
                .append("create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),");
        for (ColumnDef c : columns) {
            ddl.append('`').append(c.column()).append("` TEXT NULL COMMENT '").append(commentOf(c)).append("',");
        }
        ddl.append("PRIMARY KEY (result_id, collect_time),")
                .append("KEY idx_batch (batch_no),")
                .append("KEY idx_md5 (data_md5)")
                .append(") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
        ddl.append(partitionClause());
        executeDdl(ddl.toString());
    }

    /**
     * 执行结果表 DDL（建表/补列）。MySQL 5.7 严格模式下，业务列（全部 TEXT）超过约 195 个时
     * CREATE TABLE 会报 1118 Row size too large，但 DYNAMIC 行格式下 TEXT 全部页外存储，实际可建可写。
     * 这里仅关闭本会话的 innodb_strict_mode 执行 DDL，结束后恢复原值，不影响连接复用后的其他语句。
     */
    private void executeDdl(String ddl) {
        resultJdbc.execute((ConnectionCallback<Void>) con -> {
            boolean strict = true;
            try (Statement st = con.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT @@session.innodb_strict_mode")) {
                    if (rs.next()) {
                        strict = rs.getBoolean(1);
                    }
                }
                st.execute("SET SESSION innodb_strict_mode=0");
                st.execute(ddl);
            } finally {
                try (Statement st = con.createStatement()) {
                    st.execute("SET SESSION innodb_strict_mode=" + (strict ? "1" : "0"));
                } catch (Exception e) {
                    log.warn("恢复会话 innodb_strict_mode 失败", e);
                }
            }
            return null;
        });
    }

    /** 建表时预建「上月 ~ 未来 12 个月」分区 + pmax 兜底（MySQL 5.7 分区键必须在主键中）。 */
    private String partitionClause() {
        StringBuilder sb = new StringBuilder(" PARTITION BY RANGE COLUMNS(collect_time) (");
        YearMonth start = YearMonth.now().minusMonths(1);
        for (int i = 0; i <= 13; i++) {
            YearMonth m = start.plusMonths(i);
            sb.append("PARTITION p").append(m.format(PART_SUFFIX)).append(" VALUES LESS THAN ('")
                    .append(m.plusMonths(1).atDay(1).format(BOUNDARY)).append("'),");
        }
        return sb.append("PARTITION pmax VALUES LESS THAN (MAXVALUE))").toString();
    }

    /** 分区不足 3 个月时按需 REORGANIZE pmax 扩展，保证采集不会落到 pmax 单分区。 */
    public void ensurePartitions(String table) {
        String safe = validate(table);
        List<String> descs = resultJdbc.queryForList(
                "SELECT PARTITION_DESCRIPTION FROM information_schema.PARTITIONS "
                        + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? AND PARTITION_NAME<>'pmax' "
                        + "ORDER BY PARTITION_ORDINAL_POSITION", String.class, safe);
        if (descs.isEmpty()) {
            return;
        }
        String last = descs.get(descs.size() - 1);
        YearMonth target = YearMonth.now().plusMonths(2);
        YearMonth current = parseBoundary(last);
        while (current != null && current.isBefore(target)) {
            YearMonth next = current.plusMonths(1);
            String partition = "p" + current.format(PART_SUFFIX);
            String boundary = current.atDay(1).format(BOUNDARY);
            try {
                resultJdbc.execute("ALTER TABLE `" + safe + "` REORGANIZE PARTITION pmax INTO ("
                        + "PARTITION " + partition + " VALUES LESS THAN ('" + boundary + "'),"
                        + "PARTITION pmax VALUES LESS THAN (MAXVALUE))");
                log.info("结果表扩展分区 table={} partition={} boundary={}", safe, partition, boundary);
            } catch (Exception e) {
                log.warn("结果表分区扩展失败 table={} partition={}: {}", safe, partition, e.getMessage());
                return;
            }
            current = next;
        }
    }

    private YearMonth parseBoundary(String description) {
        if (!StringUtils.hasText(description)) {
            return null;
        }
        String d = description.replace("'", "").trim();
        if (d.length() < 7) {
            return null;
        }
        try {
            return YearMonth.parse(d.substring(0, 7));
        } catch (Exception e) {
            return null;
        }
    }

    /** 物理列名（小写）→ 列注释。 */
    private Map<String, String> existingColumns(String table) {
        Map<String, String> columns = new LinkedHashMap<>();
        resultJdbc.query("SELECT LOWER(COLUMN_NAME) AS name, IFNULL(COLUMN_COMMENT,'') AS comment "
                        + "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",
                rs -> {
                    columns.put(rs.getString("name"), rs.getString("comment"));
                }, validate(table));
        return columns;
    }

    /**
     * 历史数据回填：新表创建时把旧宽表 collect_result 中该需求的数据按映射展开写入。
     * 用 JSON_EXTRACT 逐字段展开，避免丢失既有采集结果。
     */
    private void backfill(String demandId, ResultTableMeta meta) {
        Long legacy = resultJdbc.queryForObject(
                "SELECT COUNT(1) FROM collect_result WHERE demand_id=?", Long.class, demandId);
        if (legacy == null || legacy == 0L) {
            return;
        }
        List<ColumnDef> columns = columnsOfMeta(meta);
        StringBuilder cols = new StringBuilder("job_id,batch_no,trace_id,watermark,collect_time,data_md5,row_status");
        StringBuilder sel = new StringBuilder("job_id,batch_no,trace_id,watermark,collect_time,data_md5,status");
        List<Object> args = new ArrayList<>();
        for (ColumnDef c : columns) {
            cols.append(",`").append(c.column()).append('`');
            sel.append(",JSON_UNQUOTE(JSON_EXTRACT(result_data, ?))");
            args.add("$.\"" + c.resultField().replace("\"", "\\\"") + "\"");
        }
        args.add(demandId);
        int copied = resultJdbc.update("INSERT INTO `" + validate(meta.getTableName()) + "` (" + cols + ") "
                + "SELECT " + sel + " FROM collect_result WHERE demand_id=? ORDER BY result_id", args.toArray());
        if (copied > 0) {
            ResultTableMeta update = new ResultTableMeta();
            update.setMetaId(meta.getMetaId());
            update.setRowCount((long) copied);
            update.setUpdateTime(LocalDateTime.now());
            metaMapper.updateById(update);
            meta.setRowCount((long) copied);
            log.info("历史结果回填完成 demandId={} table={} rows={}", demandId, meta.getTableName(), copied);
        }
    }

    private String validate(String table) {
        if (table == null || !TABLE_PATTERN.matcher(table).matches()) {
            throw new IllegalStateException("非法结果表名：" + table);
        }
        return table;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("结果表映射序列化失败", e);
        }
    }

    /** 结果表概览：表名/描述名/行数/字段列表，供前端按需求展示。 */
    public Map<String, Object> describe(ResultTableMeta meta) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demandId", meta.getDemandId());
        vo.put("tableKey", meta.getTableKey() == null ? "" : meta.getTableKey());
        vo.put("sourceTable", meta.getSourceTable());
        vo.put("tableName", meta.getTableName());
        vo.put("displayName", meta.getDisplayName());
        vo.put("rowCount", meta.getRowCount());
        vo.put("lastBatch", meta.getLastBatch());
        vo.put("lastCollectTime", meta.getLastCollectTime());
        vo.put("columns", columnsOfMeta(meta));
        return vo;
    }
}
