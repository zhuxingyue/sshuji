package com.company.sdp.module.m8schedule.schedule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Quartz 集群调度注册：任务启用即注册 CronTrigger，更新/停用即重建。
 * 应用启动时全量同步一次，保证 DB 配置与调度器一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuartzScheduleManager implements ApplicationRunner {

    private final Scheduler scheduler;
    private final JobMapper jobMapper;

    public void sync(CollectJob job) {
        if (!"启用".equals(job.getJobStatus())) {
            remove(job.getJobId());
            return;
        }
        if (!CronExpression.isValidExpression(job.getCronExpr())) {
            log.warn("任务 {} 的 Cron 表达式非法，跳过注册：{}", job.getJobId(), job.getCronExpr());
            return;
        }
        try {
            JobKey jobKey = JobKey.jobKey("job-" + job.getJobId());
            TriggerKey triggerKey = TriggerKey.triggerKey("trigger-" + job.getJobId());
            if (scheduler.checkExists(jobKey)) {
                scheduler.deleteJob(jobKey);
            }
            JobDetail detail = JobBuilder.newJob(QuartzJobAdapter.class)
                    .withIdentity(jobKey)
                    .usingJobData(QuartzJobAdapter.KEY_JOB_ID, job.getJobId())
                    .withDescription(job.getJobName())
                    .build();
            CronTrigger trigger = TriggerBuilder.newTrigger()
                    .withIdentity(triggerKey)
                    .forJob(jobKey)
                    .withSchedule(CronScheduleBuilder.cronSchedule(job.getCronExpr())
                            .withMisfireHandlingInstructionDoNothing())
                    .build();
            scheduler.scheduleJob(detail, trigger);
            log.info("注册任务调度 jobId={} cron={}", job.getJobId(), job.getCronExpr());
        } catch (Exception e) {
            log.error("注册任务调度失败 jobId={}", job.getJobId(), e);
        }
    }

    public void remove(String jobId) {
        try {
            scheduler.deleteJob(JobKey.jobKey("job-" + jobId));
        } catch (Exception e) {
            log.warn("移除任务调度失败 jobId={}", jobId, e);
        }
    }

    public boolean isScheduled(String jobId) {
        try {
            return scheduler.checkExists(JobKey.jobKey("job-" + jobId));
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            var jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                    .eq(CollectJob::getJobStatus, "启用"));
            jobs.forEach(this::sync);
            log.info("Quartz 调度同步完成，共 {} 个启用任务", jobs.size());
        } catch (Exception e) {
            log.error("Quartz 启动同步失败（不影响 Web 服务）", e);
        }
    }
}
