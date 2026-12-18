package com.company.sdp.integration.queue;

import com.company.sdp.module.worker.application.JobRunService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 降级实现：sdp.mq.enabled=false 时任务在进程内线程池异步执行。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "sdp.mq.enabled", havingValue = "false", matchIfMissing = true)
public class LocalJobPublisher implements JobPublisher {

    private final JobRunService jobRunService;
    private final TaskExecutor jobExecutor;

    public LocalJobPublisher(JobRunService jobRunService, @Qualifier("jobExecutor") TaskExecutor jobExecutor) {
        this.jobRunService = jobRunService;
        this.jobExecutor = jobExecutor;
    }

    @Override
    public void publish(JobMessage message) {
        log.info("本地投递任务 jobId={} traceId={} trigger={}", message.jobId(), message.traceId(), message.triggerType());
        jobExecutor.execute(() -> jobRunService.run(message));
    }
}
