package com.company.sdp.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;

/**
 * 业务库 + 结果库双数据源。
 * 业务库（primary）承载 M1~M8 主数据，由内置 SchemaMigrator 迁移；
 * 结果库（result）承载高并发结果/日志，创建连接池时同步迁移。
 * 注意：池在 Bean 方法内创建并完成迁移（已 start），不能再挂 @ConfigurationProperties，
 * 否则 Spring 后续绑定属性会因 “pool is sealed once started” 失败，故全部池参数显式设置。
 */
@Configuration
public class DataSourceConfig {

    @Bean
    @Primary
    public HikariDataSource bizDataSource(
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password,
            @Value("${spring.datasource.driver-class-name:com.mysql.cj.jdbc.Driver}") String driver,
            @Value("${spring.datasource.hikari.pool-name:biz-pool}") String poolName,
            @Value("${spring.datasource.hikari.maximum-pool-size:20}") int maxPoolSize,
            @Value("${spring.datasource.hikari.minimum-idle:2}") int minIdle,
            @Value("${spring.datasource.hikari.connection-timeout:10000}") long connectionTimeout) {
        HikariDataSource ds = build(url, username, password, driver);
        ds.setPoolName(poolName);
        ds.setMaximumPoolSize(maxPoolSize);
        ds.setMinimumIdle(minIdle);
        ds.setConnectionTimeout(connectionTimeout);
        SchemaMigrator.migrate(ds, "classpath:db/migration/biz/V*.sql", "schema_history_biz");
        return ds;
    }

    @Bean("resultDataSource")
    public HikariDataSource resultDataSource(
            @Value("${sdp.result-datasource.url}") String url,
            @Value("${sdp.result-datasource.username}") String username,
            @Value("${sdp.result-datasource.password}") String password,
            @Value("${sdp.result-datasource.driver-class-name:com.mysql.cj.jdbc.Driver}") String driver,
            @Value("${sdp.result-datasource.hikari.maximum-pool-size:10}") int maxPoolSize,
            @Value("${sdp.result-datasource.hikari.minimum-idle:1}") int minIdle) {
        HikariDataSource ds = build(url, username, password, driver);
        ds.setPoolName("result-pool");
        ds.setMaximumPoolSize(maxPoolSize);
        ds.setMinimumIdle(minIdle);
        SchemaMigrator.migrate(ds, "classpath:db/migration/result/V*.sql", "schema_history_result");
        return ds;
    }

    /** 业务库 JdbcTemplate：结果去重、统计等轻量直连场景（不参与业务实体读写）。 */
    @Bean("bizJdbcTemplate")
    public JdbcTemplate bizJdbcTemplate(@Qualifier("bizDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean("resultJdbcTemplate")
    public JdbcTemplate resultJdbcTemplate(@Qualifier("resultDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean("resultNamedJdbcTemplate")
    public NamedParameterJdbcTemplate resultNamedJdbcTemplate(@Qualifier("resultJdbcTemplate") JdbcTemplate jdbcTemplate) {
        return new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    /**
     * 采集执行服务（collection_execute_service）结果库只读数据源。
     * SERVICE 数据源触发采集后，按结果表映射从该库增量读取真实采集结果；
     * 连接池在首次 getConnection 时才建立，外部库不可达不影响平台启动。
     */
    @Bean("collectionResultDataSource")
    public HikariDataSource collectionResultDataSource(
            @Value("${sdp.collection-service.result-db.url:}") String url,
            @Value("${sdp.collection-service.result-db.username:}") String username,
            @Value("${sdp.collection-service.result-db.password:}") String password,
            @Value("${sdp.collection-service.result-db.driver-class-name:com.mysql.cj.jdbc.Driver}") String driver) {
        HikariDataSource ds = build(url, username, password, driver);
        ds.setPoolName("collection-result-pool");
        ds.setMaximumPoolSize(5);
        ds.setMinimumIdle(0);
        ds.setConnectionTimeout(5000);
        return ds;
    }

    @Bean("collectionResultJdbcTemplate")
    public JdbcTemplate collectionResultJdbcTemplate(@Qualifier("collectionResultDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    private HikariDataSource build(String url, String username, String password, String driver) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(url);
        ds.setUsername(username);
        ds.setPassword(password);
        ds.setDriverClassName(driver);
        return ds;
    }
}
