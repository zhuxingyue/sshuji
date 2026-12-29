package com.company.sdp.module.worker.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.lock.DistributedLock;
import com.company.sdp.integration.queue.JobMessage;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务执行编排：分布式锁 → DAG 前置校验 → 执行日志 → 重试 → 状态回写 → 告警。
 * 与投递方式（MQ / 进程内）解耦，两种入口共用同一执行语义。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobRunService {

    private final JobMapper jobMapper;
    private final ResultRepository resultRepository;
    private final CollectExecutor collectExecutor;
    private final AlertService alertService;
    private final DistributedLock distributedLock;
    private final ObjectMapper objectMapper;
    private final DemandApi demandApi;
    private final SourceApi sourceApi;

    @Value("${sdp.worker.retry-delay-cap-seconds:30}")
    private int retryDelayCapSeconds;

    @Value("${sdp.collection-service.wait-timeout-seconds:1800}")
    private long collectionWaitTimeoutSeconds;

    @Value("${sdp.worker.max-drain-seconds:240}")
    private int maxDrainSeconds;

    /** 进程启动时间，用于区分上次进程遗留日志与本次启动后新产生的执行日志。 */
    private final LocalDateTime bootTime = LocalDateTime.now();

    public void run(JobMessage message) {
        CollectJob job = jobMapper.selectById(message.jobId());
        if (job == null) {
            log.warn("任务不存在或已删除 jobId={}", message.jobId());
            return;
        }
        String lockKey = "sdp:lock:job:" + job.getJobId();
        long timeout = job.getTimeout() == null ? 300 : job.getTimeout();
        // 锁 TTL 覆盖「等待采集完成 + 多轮排空」的总时长，避免执行未结束时锁提前过期导致并发重复执行
        long ttl = Math.max(timeout, collectionWaitTimeoutSeconds + maxDrainSeconds) + 120L;
        String token = distributedLock.tryLock(lockKey, ttl);
        if (token == null) {
            log.warn("任务正在执行，跳过本次触发 jobId={}", job.getJobId());
            return;
        }
        LocalDateTime start = LocalDateTime.now();
        long logId = 0;
        String execType = resolveExecType(job, message.execType());
        try {
            String unmet = unmetDependency(job);
            if (unmet != null) {
                log.info("任务 {} 前置未就绪（{}），本次跳过", job.getJobId(), unmet);
                recordSkipped(job, message.traceId(), message.batchNo(), "前置任务未就绪：" + unmet,
                        execType, message.triggerType());
                return;
            }
            logId = resultRepository.insertExecLog(job.getJobId(), job.getDemandId(), message.traceId(),
                    message.batchNo(), start, execType, message.triggerType(),
                    job.getDemandSourceId(), job.getSourceKey(), job.getSourceId());
            updateJobStatus(job, "运行中", start);
            CollectExecutor.ExecResult result = executeWithRetry(job, message, logId, execType);
            try {
                resultRepository.updateExecStages(logId, result.fetchMs(), result.transformMs(),
                        result.writeMs(), result.qualityMs());
            } catch (Exception e) {
                log.warn("回写阶段耗时失败 logId={}: {}", logId, e.getMessage());
            }
            LocalDateTime end = LocalDateTime.now();
            resultRepository.finishExecLog(logId, start, end, result.rowCount(), "成功", null);
            updateJobStatus(job, "成功", end);
            log.info("任务执行成功 jobId={} batchNo={} rows={} 耗时={}ms", job.getJobId(), message.batchNo(),
                    result.rowCount(), Duration.between(start, end).toMillis());
        } catch (Exception e) {
            LocalDateTime end = LocalDateTime.now();
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (logId > 0) {
                resultRepository.finishExecLog(logId, start, end, 0, "失败", msg);
            }
            updateJobStatus(job, "失败", end);
            String sourceSuffix = StringUtils.hasText(job.getSourceKey()) && !"default".equals(job.getSourceKey())
                    ? "（数据源：" + job.getSourceKey() + "）" : "";
            alertService.raiseJobFailure(job.getJobId(), job.getDemandId(),
                    "任务《" + job.getJobName() + "》执行失败" + sourceSuffix + "：" + msg);
            log.error("任务执行失败 jobId={} batchNo={}", job.getJobId(), message.batchNo(), e);
        } finally {
            distributedLock.unlock(lockKey, token);
        }
    }

    /** 记录被跳过的调度（DAG 上游未就绪 / 映射不完整），保证下游不触发且链路可追溯。 */
    public void recordSkipped(CollectJob job, String traceId, String batchNo, String reason,
                              String execType, String triggerType) {
        try {
            LocalDateTime now = LocalDateTime.now();
            resultRepository.insertSkippedLog(job.getJobId(), job.getDemandId(),
                    StringUtils.hasText(traceId) ? traceId : com.company.sdp.common.Ids.traceId(),
                    StringUtils.hasText(batchNo) ? batchNo : com.company.sdp.common.Ids.batchNo(job.getJobId()),
                    now, StringUtils.hasText(execType) ? execType : job.getExecTypeDefault(),
                    StringUtils.hasText(triggerType) ? triggerType : "CRON", reason,
                    job.getDemandSourceId(), job.getSourceKey(), job.getSourceId());
            updateJobStatus(job, "跳过", now);
        } catch (Exception e) {
            log.warn("记录跳过日志失败 jobId={}: {}", job.getJobId(), e.getMessage());
        }
    }

    /** 启动时清理上次进程异常退出遗留的「运行中」日志，并同步任务最近执行状态。 */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedExecutions() {
        try {
            List<Map<String, Object>> runningLogs = resultRepository.runningLogs();
            if (!runningLogs.isEmpty()) {
                recoverRunningLogs(runningLogs);
            }
        } catch (Exception e) {
            log.warn("检查中断任务日志失败：{}", e.getMessage());
        }
        reconcileStaleRunningJobs();
    }

    private void recoverRunningLogs(List<Map<String, Object>> runningLogs) {
        Map<String, List<Map<String, Object>>> byJob = new LinkedHashMap<>();
        for (Map<String, Object> row : runningLogs) {
            String jobId = String.valueOf(row.get("job_id"));
            byJob.computeIfAbsent(jobId, k -> new ArrayList<>()).add(row);
        }
        for (Map.Entry<String, List<Map<String, Object>>> entry : byJob.entrySet()) {
            String jobId = entry.getKey();
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime latestStart = null;
            int recovered = 0;
            for (Map<String, Object> row : entry.getValue()) {
                long logId = ((Number) row.get("log_id")).longValue();
                LocalDateTime start = toDateTime(row.get("start_time"));
                if (!start.isBefore(bootTime)) {
                    continue;
                }
                if (resultRepository.interruptExecLog(logId, start, now, "服务重启，执行中断") > 0) {
                    recovered++;
                    if (latestStart == null || start.isAfter(latestStart)) {
                        latestStart = start;
                    }
                }
            }
            if (latestStart != null) {
                CollectJob job = jobMapper.selectById(jobId);
                // 日志 start_time 与任务 last_exec_time 均按秒级对齐比较，避免毫秒舍入导致相等判定失败
                LocalDateTime lastExec = job == null ? null : job.getLastExecTime();
                if (job != null && (lastExec == null
                        || !latestStart.truncatedTo(ChronoUnit.SECONDS)
                        .isBefore(lastExec.truncatedTo(ChronoUnit.SECONDS)))) {
                    CollectJob update = new CollectJob();
                    update.setJobId(jobId);
                    update.setLastExecStatus("失败");
                    update.setLastExecTime(now.truncatedTo(ChronoUnit.MILLIS));
                    jobMapper.updateById(update);
                }
                log.warn("启动恢复中断执行日志 jobId={} count={}", jobId, recovered);
            }
        }
    }

    /** 兜底修复：任务最近状态停留在「运行中」但最新执行日志已结束时，同步为日志实际状态。 */
    private void reconcileStaleRunningJobs() {
        try {
            List<CollectJob> runningJobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                    .eq(CollectJob::getLastExecStatus, "运行中"));
            for (CollectJob job : runningJobs) {
                Map<String, Object> latest = resultRepository.latestLog(job.getJobId());
                if (latest == null) {
                    continue;
                }
                String status = latest.get("exec_status") == null ? null : String.valueOf(latest.get("exec_status"));
                if (!StringUtils.hasText(status) || "运行中".equals(status)) {
                    continue;
                }
                CollectJob update = new CollectJob();
                update.setJobId(job.getJobId());
                update.setLastExecStatus(status);
                update.setLastExecTime(toDateTime(latest.get("start_time")).truncatedTo(ChronoUnit.MILLIS));
                jobMapper.updateById(update);
                log.warn("修正任务最近执行状态 jobId={} 运行中 -> {}", job.getJobId(), status);
            }
        } catch (Exception e) {
            log.warn("修正任务最近执行状态失败：{}", e.getMessage());
        }
    }

    private LocalDateTime toDateTime(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt;
        }
        return LocalDateTime.now();
    }

    /**
     * 执行来源标注：AI 自动化脚本数据源（AI_SCRIPT）统一标为 ai_generated，
     * 保障结果表/执行日志可追溯生成来源，不受调度任务默认 exec_type 影响。
     */
    private String resolveExecType(CollectJob job, String messageExecType) {
        String base = StringUtils.hasText(messageExecType) ? messageExecType.trim() : job.getExecTypeDefault();
        if ("ai_generated".equals(base)) {
            return base;
        }
        try {
            DemandApi.Snapshot demand = demandApi.load(job.getDemandId());
            String sourceType = null;
            String sourceId = StringUtils.hasText(job.getSourceId()) ? job.getSourceId()
                    : (demand == null ? null : demand.sourceId());
            if (StringUtils.hasText(sourceId)) {
                sourceType = sourceApi.sourceType(sourceId);
            }
            if (!StringUtils.hasText(sourceType) && demand != null) {
                sourceType = demand.sourceType();
            }
            if ("AI_SCRIPT".equals(sourceType)) {
                return "ai_generated";
            }
        } catch (Exception e) {
            log.warn("解析任务执行来源失败 jobId={}: {}", job.getJobId(), e.getMessage());
        }
        return base;
    }

    private CollectExecutor.ExecResult executeWithRetry(CollectJob job, JobMessage message, long logId, String execType) {
        int maxRetry = message.attempt() > 0 ? 0 : (job.getRetryTimes() == null ? 0 : job.getRetryTimes());
        int interval = job.getRetryInterval() == null ? 60 : job.getRetryInterval();
        Exception last = null;
        for (int attempt = 0; attempt <= maxRetry; attempt++) {
            try {
                return collectExecutor.execute(job, message.traceId(), message.batchNo(), execType);
            } catch (Exception e) {
                last = e;
                log.warn("任务 {} 第 {} 次执行失败：{}", job.getJobId(), attempt + 1, e.getMessage());
                if (attempt < maxRetry) {
                    sleep(Math.min(interval, retryDelayCapSeconds));
                }
            }
        }
        throw last == null ? new IllegalStateException("任务执行失败") : new IllegalStateException(last.getMessage(), last);
    }

    private String unmetDependency(CollectJob job) {
        if (!StringUtils.hasText(job.getDependsOn())) {
            return null;
        }
        try {
            List<String> deps = objectMapper.readValue(job.getDependsOn(), new TypeReference<List<String>>() {
            });
            for (String depId : deps) {
                CollectJob dep = jobMapper.selectById(depId);
                if (dep == null) {
                    return "前置任务不存在：" + depId;
                }
                if (!"成功".equals(dep.getLastExecStatus())) {
                    return "前置任务未成功：" + dep.getJobName();
                }
            }
            return null;
        } catch (Exception e) {
            return "前置任务配置解析失败";
        }
    }

    private void updateJobStatus(CollectJob job, String status, LocalDateTime time) {
        CollectJob update = new CollectJob();
        update.setJobId(job.getJobId());
        update.setLastExecStatus(status);
        // 与 job_exec_log.start_time 保持毫秒级一致，避免恢复比对时精度不一致
        update.setLastExecTime(time.truncatedTo(ChronoUnit.MILLIS));
        jobMapper.updateById(update);
    }

    private void sleep(int seconds) {
        try {
            Thread.sleep(seconds * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 供任务详情展示：最近一次执行与水位线。 */
    public Map<String, Object> runtimeInfo(String jobId) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("latestLog", resultRepository.latestLog(jobId));
        vo.put("latestSuccess", resultRepository.latestSuccessfulLog(jobId));
        return vo;
    }
}
