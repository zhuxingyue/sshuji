package com.company.sdp.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.quartz.SchedulerFactoryBeanCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * Quartz JDBC 集群配置。
 * 项目存在双数据源（biz / result），Spring Boot 的 QuartzAutoConfiguration 因
 * “非单一 DataSource” 不会自动注入 Quartz 的数据源，导致
 * SchedulerConfigException: DataSource name not set。
 * 这里显式把业务库交给 SchedulerFactoryBean（QRTZ_* 表位于 sdp_biz）。
 */
@Configuration
public class QuartzConfig {

    @Bean
    public SchedulerFactoryBeanCustomizer quartzDataSourceCustomizer(
            @Qualifier("bizDataSource") DataSource dataSource) {
        return schedulerFactoryBean -> schedulerFactoryBean.setDataSource(dataSource);
    }
}
