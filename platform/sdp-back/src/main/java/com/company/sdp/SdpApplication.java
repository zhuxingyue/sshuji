package com.company.sdp;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 数据采集平台 sdp-back 启动类。
 * 模块化单体：M1 需求与映射 / M2 数据源与合规 / M3 权限与审批 / M4 质量 /
 * M5 监控告警 / M8 调度；Worker 执行链路以进程内线程池 + 可切换 MQ 方式承载。
 */
@SpringBootApplication
@EnableAsync
// 仅扫描各模块的 mapper 包，不能扫到 com.company.sdp.module 根，
// 否则 DemandApi / SourceApi 等业务接口会被误注册为 MyBatis 代理（Invalid bound statement）。
@MapperScan({
        "com.company.sdp.module.m1demand.mapper",
        "com.company.sdp.module.m2source.mapper",
        "com.company.sdp.module.m2credential.mapper",
        "com.company.sdp.module.m3auth.mapper",
        "com.company.sdp.module.m8schedule.mapper",
        "com.company.sdp.module.monitor.mapper",
        "com.company.sdp.module.result.mapper",
        "com.company.sdp.module.quality.mapper",
        "com.company.sdp.module.compliance.mapper",
        "com.company.sdp.module.audit.mapper",
        "com.company.sdp.module.openapi.mapper",
        "com.company.sdp.module.webhook.mapper",
        "com.company.sdp.module.agent.mapper"
})
public class SdpApplication {

    public static void main(String[] args) {
        SpringApplication.run(SdpApplication.class, args);
    }
}
