package com.company.sdp.module.webhook.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Webhook 投递记录：首次投递失败按指数退避重试，超过最大次数进入「待人工处理」，可手动补偿重试。
 */
@Data
@TableName("webhook_delivery")
public class WebhookDelivery {

    @TableId(value = "delivery_id", type = IdType.INPUT)
    private String deliveryId;
    private String subId;
    private String eventType;
    private String payload;
    private String status;
    private Integer attemptCount;
    private Integer maxAttempts;
    private Integer responseCode;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastError;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime nextRetryTime;
    private LocalDateTime deliveredTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    @TableField(exist = false)
    private String subscriptionName;
    @TableField(exist = false)
    private String subscriptionUrl;
}
