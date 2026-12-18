package com.company.sdp.module.dashboard.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.R;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.result.application.ResultAppService;
import com.company.sdp.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作台：需求/数据源/任务/结果/告警聚合指标 + 近 7 天趋势 + 最近任务。
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DemandMapper demandMapper;
    private final SourceMapper sourceMapper;
    private final JobMapper jobMapper;
    private final ResultAppService resultAppService;
    private final AlertService alertService;

    @GetMapping("/summary")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> summary() {
        Map<String, Object> vo = new LinkedHashMap<>();
        // 工作台对所有角色开放，各模块数据按查看权限返回（无权限模块不返回对应键）
        boolean canDemand = SecurityUtils.hasPermission("demand:view");
        boolean canSource = SecurityUtils.hasPermission("source:view");
        boolean canJob = SecurityUtils.hasPermission("job:view");
        boolean canResult = SecurityUtils.hasPermission("result:view");
        boolean canMonitor = SecurityUtils.hasPermission("monitor:view");
        if (canDemand) {
            vo.put("demands", demandStats());
        }
        if (canSource) {
            vo.put("sources", sourceStats());
        }
        if (canJob) {
            vo.put("jobs", jobStats());
        }
        if (canResult) {
            vo.put("results", resultAppService.stats());
        }
        if (canMonitor) {
            Map<String, Object> alerts = new LinkedHashMap<>();
            alerts.put("pending", alertService.page(1, 1, "待处理", null, null).getTotal());
            alerts.put("recent", alertService.recent(5));
            vo.put("alerts", alerts);
        }
        if (canResult) {
            vo.put("trend", resultAppService.trend(7));
        }
        if (canJob) {
            vo.put("recentJobs", recentJobs());
        }
        return R.ok(vo);
    }

    private Map<String, Object> demandStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", demandMapper.selectCount(new LambdaQueryWrapper<>()));
        m.put("pending", count(DemandStateMachine.PENDING));
        m.put("developing", count(DemandStateMachine.DEVELOPING));
        m.put("collecting", count(DemandStateMachine.COLLECTING));
        m.put("done", count(DemandStateMachine.DONE));
        m.put("rejected", count(DemandStateMachine.REJECTED));
        return m;
    }

    private long count(String status) {
        return demandMapper.selectCount(new LambdaQueryWrapper<CollectDemand>()
                .eq(CollectDemand::getStatus, status));
    }

    private Map<String, Object> sourceStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", sourceMapper.selectCount(new LambdaQueryWrapper<>()));
        m.put("enabled", sourceMapper.selectCount(new LambdaQueryWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getStatus, "启用")));
        m.put("abnormal", sourceMapper.selectCount(new LambdaQueryWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getHealthStatus, "异常")));
        return m;
    }

    private Map<String, Object> jobStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", jobMapper.selectCount(new LambdaQueryWrapper<>()));
        m.put("enabled", jobMapper.selectCount(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getJobStatus, "启用")));
        m.put("failed", jobMapper.selectCount(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getLastExecStatus, "失败")));
        return m;
    }

    private List<CollectJob> recentJobs() {
        return jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .isNotNull(CollectJob::getLastExecTime)
                .orderByDesc(CollectJob::getLastExecTime)
                .last("limit 8"));
    }
}
