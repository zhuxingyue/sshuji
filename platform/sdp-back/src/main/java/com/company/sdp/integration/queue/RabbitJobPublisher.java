package com.company.sdp.integration.queue;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 生产实现：任务投递 RabbitMQ，支持多节点 worker 消费与失败重试队列。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "sdp.mq.enabled", havingValue = "true")
public class RabbitJobPublisher implements JobPublisher {

    private final RabbitTemplate rabbitTemplate;

    @Override
    public void publish(JobMessage message) {
        log.info("MQ 投递任务 jobId={} traceId={} trigger={}", message.jobId(), message.traceId(), message.triggerType());
        rabbitTemplate.convertAndSend(RabbitJobConfig.EXCHANGE, RabbitJobConfig.RK_EXECUTE, message);
    }

    public void retry(JobMessage message) {
        rabbitTemplate.convertAndSend(RabbitJobConfig.EXCHANGE, RabbitJobConfig.RK_RETRY, message);
    }
}
