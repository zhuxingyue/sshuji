package com.company.sdp.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 内置版本化迁移器（替代 Flyway）。
 * 背景：目标库为 MySQL 5.7.33，Flyway Community 9.x 起不再支持 5.7（Teams 才支持），
 * 故沿用 Flyway 的命名/版本表语义自实现：V{n}__desc.sql 顺序执行，schema_history_* 记录已应用版本。
 */
@Slf4j
public final class SchemaMigrator {

    private SchemaMigrator() {
    }

    public static void migrate(DataSource ds, String locationPattern, String historyTable) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE IF NOT EXISTS " + historyTable + " ("
                + "version VARCHAR(32) NOT NULL, "
                + "script VARCHAR(255) NOT NULL, "
                + "checksum VARCHAR(64) NOT NULL, "
                + "applied_at DATETIME(3) NOT NULL, "
                + "PRIMARY KEY (version)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
        Set<String> applied = new HashSet<>(jdbc.queryForList("SELECT version FROM " + historyTable, String.class));
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(locationPattern);
            List<Resource> ordered = Arrays.stream(resources)
                    .sorted(Comparator.comparing(SchemaMigrator::versionOf))
                    .toList();
            for (Resource resource : ordered) {
                String filename = resource.getFilename();
                String version = versionOf(resource);
                if (applied.contains(version)) {
                    continue;
                }
                log.info("执行数据库脚本 {} ({})", version, filename);
                try (Connection conn = ds.getConnection()) {
                    conn.setAutoCommit(true);
                    ScriptUtils.executeSqlScript(conn, new EncodedResource(resource, StandardCharsets.UTF_8));
                }
                jdbc.update("INSERT INTO " + historyTable + "(version,script,checksum,applied_at) VALUES(?,?,?,?)",
                        version, filename, checksum(resource), Timestamp.valueOf(LocalDateTime.now()));
            }
        } catch (Exception e) {
            throw new IllegalStateException("数据库脚本迁移失败：" + e.getMessage(), e);
        }
    }

    private static String versionOf(Resource resource) {
        String name = resource.getFilename();
        if (name == null) {
            return "";
        }
        int start = name.indexOf('V');
        int end = name.indexOf("__");
        if (start < 0 || end <= start) {
            return name;
        }
        return name.substring(start + 1, end);
    }

    private static String checksum(Resource resource) {
        try (var in = resource.getInputStream()) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
