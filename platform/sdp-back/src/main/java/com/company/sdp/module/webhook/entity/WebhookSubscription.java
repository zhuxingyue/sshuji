package com.company.sdp.module.webhook.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 迭代二（FR-06/结果订阅）：Webhook 订阅，secret 加密存储，仅创建/重置时一次性返回明文。
 */
@Data
@TableName("webhook_subscription")
public class WebhookSubscription {

    @TableId(value = "sub_id", type = IdType.INPUT)
    private String subId;
    private String name;
    private String url;
    private String secret;
    private String events;
    private String status;
    private String ownerId;
    private LocalDateTime lastSuccessTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 仅创建/重置密钥时一次性返回明文，不落库。 */
    @TableField(exist = false)
    private String secretPlain;
    @TableField(exist = false)
    private String ownerName;
}
