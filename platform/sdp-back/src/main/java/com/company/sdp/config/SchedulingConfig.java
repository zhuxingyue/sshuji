package com.company.sdp.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 迭代二：启用 Spring 定时任务（告警通知补发、Webhook 投递重试、开放 API 幂等缓存清理等）。
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
