package com.company.sdp.integration.queue;

import com.company.sdp.module.worker.application.JobRunService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * MQ 消费端：手动 ACK。
 * 执行异常时 nack 且不重回原队列，避免热循环；重试由执行编排内部完成，失败同时产生告警。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "sdp.mq.enabled", havingValue = "true")
public class RabbitJobListener {

    private final JobRunService jobRunService;

    @RabbitListener(queues = RabbitJobConfig.QUEUE_EXECUTE)
    public void onExecute(JobMessage message, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        log.info("MQ 消费任务 jobId={} batchNo={} traceId={}", message.jobId(), message.batchNo(), message.traceId());
        try {
            jobRunService.run(message);
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.error("MQ 任务处理异常，已放弃本条消息 jobId={} batchNo={}", message.jobId(), message.batchNo(), e);
            channel.basicNack(deliveryTag, false, false);
        }
    }
}
