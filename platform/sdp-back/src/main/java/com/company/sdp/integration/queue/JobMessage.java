package com.company.sdp.integration.queue;

import java.io.Serializable;

/**
 * 任务执行消息：MQ 与进程内执行共用同一结构，保证降级切换时行为一致。
 */
public record JobMessage(String jobId, String traceId, String batchNo, String execType,
                         String triggerType, int attempt) implements Serializable {

    public JobMessage nextAttempt() {
        return new JobMessage(jobId, traceId, batchNo, execType, "RETRY", attempt + 1);
    }
}
