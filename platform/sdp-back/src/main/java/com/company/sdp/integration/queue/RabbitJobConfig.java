package com.company.sdp.integration.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 拓扑（sdp.mq.enabled=true 时生效）：
 * 执行队列消费失败后进入 TTL 重试队列，到期经死信回流执行队列。
 */
@Configuration
@ConditionalOnProperty(name = "sdp.mq.enabled", havingValue = "true")
public class RabbitJobConfig {

    public static final String EXCHANGE = "sdp.job.exchange";
    public static final String QUEUE_EXECUTE = "sdp.job.execute";
    public static final String QUEUE_RETRY = "sdp.job.retry";
    public static final String RK_EXECUTE = "job.execute";
    public static final String RK_RETRY = "job.retry";

    @Bean
    public DirectExchange jobExchange() {
        return new DirectExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue jobExecuteQueue() {
        return QueueBuilder.durable(QUEUE_EXECUTE).build();
    }

    @Bean
    public Queue jobRetryQueue() {
        return QueueBuilder.durable(QUEUE_RETRY)
                .ttl(60000)
                .deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey(RK_EXECUTE)
                .build();
    }

    @Bean
    public Binding executeBinding(Queue jobExecuteQueue, DirectExchange jobExchange) {
        return BindingBuilder.bind(jobExecuteQueue).to(jobExchange).with(RK_EXECUTE);
    }

    @Bean
    public Binding retryBinding(Queue jobRetryQueue, DirectExchange jobExchange) {
        return BindingBuilder.bind(jobRetryQueue).to(jobExchange).with(RK_RETRY);
    }

    @Bean
    public MessageConverter jobMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }
}
