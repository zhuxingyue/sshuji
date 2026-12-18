package com.company.sdp.module.m8schedule.schedule;

import com.company.sdp.common.SpringContext;
import com.company.sdp.module.m8schedule.application.JobAppService;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;

/**
 * Quartz 与业务解耦：JobDetail 只携带 jobId，执行时回调应用服务。
 */
@Slf4j
@DisallowConcurrentExecution
public class QuartzJobAdapter implements Job {

    public static final String KEY_JOB_ID = "jobId";

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        String jobId = context.getMergedJobDataMap().getString(KEY_JOB_ID);
        try {
            SpringContext.getBean(JobAppService.class).triggerByCron(jobId);
        } catch (Exception e) {
            log.error("Quartz 触发任务失败 jobId={}", jobId, e);
            throw new JobExecutionException(e, false);
        }
    }
}
