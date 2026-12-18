package com.company.sdp.module.monitor.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 告警通知送达记录（迭代二）：同一告警 + 渠道唯一，跟踪多渠道送达与重试。
 */
@Data
@TableName("alert_notify_log")
public class AlertNotifyLog {

    @TableId(type = IdType.INPUT)
    private String notifyId;
    private String alertId;
    private String ruleId;
    private String channel;
    private String target;
    private String status;
    private Integer attemptCount;
    private String errorMsg;
    private LocalDateTime nextRetryTime;
    private LocalDateTime sentTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 展示用：告警内容/级别与规则名称（不落库）。 */
    @TableField(exist = false)
    private String alertContent;
    @TableField(exist = false)
    private String alertLevel;
    @TableField(exist = false)
    private String ruleName;
}
