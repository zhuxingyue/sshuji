package com.company.sdp.module.monitor.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 告警静默窗口（迭代二）：窗口内命中规则 / 任务 / 级别的告警通知不再外发。
 * 告警记录本身照常落库，窗口结束后不补发，支持人工补发。
 */
@Data
@TableName("alert_silence")
public class AlertSilence {

    @TableId(type = IdType.INPUT)
    private String silenceId;
    private String name;
    /** 空 = 全部规则 */
    private String ruleId;
    /** 空 = 全部任务 */
    private String jobId;
    /** 空 = 全部级别 */
    private String level;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private String reason;
    private String status;
    private String ownerId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 非表字段：规则名称（列表展示用）。 */
    @TableField(exist = false)
    private String ruleName;
    /** 非表字段：当前时刻是否处于窗口内（列表展示用）。 */
    @TableField(exist = false)
    private Boolean active;
    /** 非表字段：创建人姓名（列表展示用）。 */
    @TableField(exist = false)
    private String ownerName;
}
