package com.company.sdp.module.monitor.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("alert_rule")
public class AlertRule {

    @TableId(type = IdType.INPUT)
    private String ruleId;
    private String ruleName;
    private String metric;
    private String threshold;
    private String level;
    private String notifyChannel;
    private Integer repeatInterval;
    private String status;
    private LocalDateTime createTime;
}
