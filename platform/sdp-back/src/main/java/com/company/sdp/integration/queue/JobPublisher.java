package com.company.sdp.integration.queue;

/**
 * 任务投递端口：RabbitMQ 可用时走队列（集群消费），不可用时进程内异步执行（单节点兜底）。
 */
public interface JobPublisher {

    void publish(JobMessage message);
}
