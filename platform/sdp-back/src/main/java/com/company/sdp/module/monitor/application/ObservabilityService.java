package com.company.sdp.module.monitor.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.company.sdp.module.monitor.entity.AlertNotifyLog;
import com.company.sdp.module.monitor.entity.AlertRecord;
import com.company.sdp.module.monitor.mapper.AlertNotifyLogMapper;
import com.company.sdp.module.monitor.mapper.AlertRecordMapper;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 迭代二（M2 可观测）：运行看板聚合指标与批次全链路追踪。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ObservabilityService {

    private final ResultRepository resultRepository;
    private final AlertService alertService;
    private final AlertRecordMapper alertRecordMapper;
    private final AlertNotifyLogMapper alertNotifyLogMapper;
    private final DemandMapper demandMapper;
    private final JobMapper jobMapper;

    public Map<String, Object> overview() {
        Map<String, Object> vo = new LinkedHashMap<>();
        Map<String, Object> exec = resultRepository.execOverview();
        long totalRuns = num(exec.get("totalRuns"));
        long successRuns = num(exec.get("successRuns"));
        exec.put("successRate", totalRuns == 0 ? 100.0 : rate(successRuns, totalRuns));
        vo.put("exec", exec);

        Map<String, Object> quality = resultRepository.qualitySummary();
        long totalBatches = num(quality.get("totalBatches"));
        long passedBatches = num(quality.get("passedBatches"));
        quality.put("passRate", totalBatches == 0 ? 100.0 : rate(passedBatches, totalBatches));
        vo.put("quality", quality);

        Map<String, Object> alerts = new LinkedHashMap<>();
        alerts.put("total", alertRecordMapper.selectCount(null));
        alerts.put("pending", alertRecordMapper.selectCount(new LambdaQueryWrapper<AlertRecord>()
                .eq(AlertRecord::getHandleStatus, "待处理")));
        alerts.put("processing", alertRecordMapper.selectCount(new LambdaQueryWrapper<AlertRecord>()
                .eq(AlertRecord::getHandleStatus, "处理中")));
        alerts.put("closed", alertRecordMapper.selectCount(new LambdaQueryWrapper<AlertRecord>()
                .eq(AlertRecord::getHandleStatus, "已关闭")));
        alerts.put("byLevel", alertRecordMapper.selectMaps(new QueryWrapper<AlertRecord>()
                .select("level", "COUNT(1) AS total").groupBy("level")));
        vo.put("alerts", alerts);

        Map<String, Object> notify = new LinkedHashMap<>();
        notify.put("total", alertNotifyLogMapper.selectCount(null));
        notify.put("byStatus", alertNotifyLogMapper.selectMaps(new QueryWrapper<AlertNotifyLog>()
                .select("status", "COUNT(1) AS total").groupBy("status")));
        vo.put("notify", notify);

        Map<String, Object> jobs = new LinkedHashMap<>();
        jobs.put("total", jobMapper.selectCount(null));
        jobs.put("enabled", jobMapper.selectCount(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getJobStatus, "启用")));
        vo.put("jobs", jobs);
        vo.put("demands", Map.of("total", demandMapper.selectCount(null)));

        List<AlertRecord> recentAlerts = alertService.recent(10);
        enrichAlerts(recentAlerts);
        vo.put("recentAlerts", recentAlerts);

        List<Map<String, Object>> recentTraces = resultRepository.pageTraces(null, null, null, null, 1, 8).getList();
        enrichTraces(recentTraces);
        vo.put("recentTraces", recentTraces);
        return vo;
    }

    public PageResult<Map<String, Object>> traces(long page, long pageSize, String jobId, String demandId,
                                                  String status, String traceId) {
        PageResult<Map<String, Object>> result = resultRepository.pageTraces(jobId, demandId, status, traceId,
                page, pageSize);
        enrichTraces(result.getList());
        return result;
    }

    public Map<String, Object> trace(String traceId) {
        if (!StringUtils.hasText(traceId)) {
            throw BizException.badRequest("traceId 不能为空");
        }
        Map<String, Object> log = resultRepository.findTrace(traceId);
        if (log == null) {
            throw BizException.notFound("执行链路不存在：" + traceId);
        }
        enrichTraces(List.of(log));
        String jobId = str(log.get("jobId"));
        String demandId = str(log.get("demandId"));
        String batchNo = str(log.get("batchNo"));
        String execStatus = str(log.get("execStatus"));
        String errorMsg = str(log.get("errorMsg"));

        Map<String, Object> quality = StringUtils.hasText(demandId) && StringUtils.hasText(batchNo)
                ? resultRepository.qualityByBatch(demandId, batchNo) : null;

        List<AlertRecord> alerts = new ArrayList<>();
        if (StringUtils.hasText(jobId)) {
            LocalDateTime start = toDateTime(log.get("startTime"));
            LambdaQueryWrapper<AlertRecord> q = new LambdaQueryWrapper<AlertRecord>()
                    .eq(AlertRecord::getJobId, jobId)
                    .orderByDesc(AlertRecord::getAlertTime)
                    .last("limit 20");
            if (start != null) {
                q.ge(AlertRecord::getAlertTime, start.minusMinutes(1));
            }
            alerts = alertRecordMapper.selectList(q);
            enrichAlerts(alerts);
        }
        List<AlertNotifyLog> notifyLogs = new ArrayList<>();
        if (!alerts.isEmpty()) {
            List<String> alertIds = alerts.stream().map(AlertRecord::getRecordId).toList();
            notifyLogs = alertNotifyLogMapper.selectList(new LambdaQueryWrapper<AlertNotifyLog>()
                    .in(AlertNotifyLog::getAlertId, alertIds)
                    .orderByAsc(AlertNotifyLog::getCreateTime));
        }

        String failureStage = resolveFailureStage(execStatus, errorMsg, log);
        List<Map<String, Object>> stages = buildStages(log, execStatus, failureStage);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("trace", log);
        vo.put("stages", stages);
        vo.put("totalDuration", log.get("duration"));
        vo.put("failureStage", failureStage);
        vo.put("failureReason", errorMsg);
        vo.put("quality", quality);
        vo.put("alerts", alerts);
        vo.put("notifyLogs", notifyLogs);
        return vo;
    }

    private List<Map<String, Object>> buildStages(Map<String, Object> log, String execStatus, String failureStage) {
        List<Map<String, Object>> stages = new ArrayList<>();
        stages.add(stage("fetch", "数据拉取", log.get("fetchMs"), execStatus, failureStage));
        stages.add(stage("transform", "字段映射与去重", log.get("transformMs"), execStatus, failureStage));
        stages.add(stage("write", "结果入库", log.get("writeMs"), execStatus, failureStage));
        stages.add(stage("quality", "质量评分", log.get("qualityMs"), execStatus, failureStage));
        return stages;
    }

    private Map<String, Object> stage(String key, String label, Object rawMs, String execStatus, String failureStage) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("key", key);
        s.put("label", label);
        Integer ms = rawMs instanceof Number n ? n.intValue() : null;
        s.put("durationMs", ms);
        if (ms != null) {
            s.put("status", "完成");
        } else if ("失败".equals(execStatus) && key.equals(failureStage)) {
            s.put("status", "失败");
        } else {
            s.put("status", "未记录");
        }
        return s;
    }

    private String resolveFailureStage(String execStatus, String errorMsg, Map<String, Object> log) {
        if ("跳过".equals(execStatus)) {
            return "dependency";
        }
        if (!"失败".equals(execStatus) && !"超时".equals(execStatus)) {
            return null;
        }
        String msg = errorMsg == null ? "" : errorMsg.toLowerCase();
        if (msg.contains("数据源") || msg.contains("拉取") || msg.contains("适配器") || msg.contains("连接")
                || msg.contains("sql") || msg.contains("fetch") || msg.contains("接口")) {
            return "fetch";
        }
        if (msg.contains("映射") || msg.contains("转换") || msg.contains("去重") || msg.contains("字段")) {
            return "transform";
        }
        if (msg.contains("入库") || msg.contains("写入") || msg.contains("结果表") || msg.contains("insert")) {
            return "write";
        }
        if (msg.contains("质量")) {
            return "quality";
        }
        if (log.get("fetchMs") == null) {
            return "fetch";
        }
        if (log.get("transformMs") == null) {
            return "transform";
        }
        if (log.get("writeMs") == null) {
            return "write";
        }
        return "quality";
    }

    private void enrichTraces(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Set<String> demandIds = rows.stream().map(r -> str(r.get("demandId")))
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Set<String> jobIds = rows.stream().map(r -> str(r.get("jobId")))
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Map<String, String> demandNames = new LinkedHashMap<>();
        if (!demandIds.isEmpty()) {
            for (CollectDemand d : demandMapper.selectBatchIds(demandIds)) {
                demandNames.put(d.getDemandId(), d.getDemandName());
            }
        }
        Map<String, String> jobNames = new LinkedHashMap<>();
        if (!jobIds.isEmpty()) {
            for (CollectJob j : jobMapper.selectBatchIds(jobIds)) {
                jobNames.put(j.getJobId(), j.getJobName());
            }
        }
        for (Map<String, Object> row : rows) {
            String demandId = str(row.get("demandId"));
            String jobId = str(row.get("jobId"));
            row.put("demandName", demandNames.getOrDefault(demandId, demandId));
            row.put("jobName", jobNames.getOrDefault(jobId, jobId));
        }
    }

    private void enrichAlerts(List<AlertRecord> alerts) {
        if (alerts == null || alerts.isEmpty()) {
            return;
        }
        Set<String> demandIds = new LinkedHashSet<>();
        Set<String> jobIds = new LinkedHashSet<>();
        for (AlertRecord a : alerts) {
            if (StringUtils.hasText(a.getDemandId())) {
                demandIds.add(a.getDemandId());
            }
            if (StringUtils.hasText(a.getJobId())) {
                jobIds.add(a.getJobId());
            }
        }
        Map<String, String> demandNames = new LinkedHashMap<>();
        if (!demandIds.isEmpty()) {
            for (CollectDemand d : demandMapper.selectBatchIds(demandIds)) {
                demandNames.put(d.getDemandId(), d.getDemandName());
            }
        }
        Map<String, String> jobNames = new LinkedHashMap<>();
        if (!jobIds.isEmpty()) {
            for (CollectJob j : jobMapper.selectBatchIds(jobIds)) {
                jobNames.put(j.getJobId(), j.getJobName());
            }
        }
        for (AlertRecord a : alerts) {
            if (StringUtils.hasText(a.getDemandId())) {
                a.setDemandName(demandNames.getOrDefault(a.getDemandId(), a.getDemandId()));
            }
            if (StringUtils.hasText(a.getJobId())) {
                a.setJobName(jobNames.getOrDefault(a.getJobId(), a.getJobId()));
            }
        }
    }

    private LocalDateTime toDateTime(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt;
        }
        return null;
    }

    private long num(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private double rate(long part, long total) {
        if (total == 0) {
            return 0.0;
        }
        return BigDecimal.valueOf(part * 100.0 / total).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
