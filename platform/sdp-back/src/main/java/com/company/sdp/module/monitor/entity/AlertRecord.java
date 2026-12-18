package com.company.sdp.module.monitor.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("alert_record")
public class AlertRecord {

    @TableId(type = IdType.INPUT)
    private String recordId;
    private String ruleId;
    private String demandId;
    private String jobId;
    private LocalDateTime alertTime;
    private String level;
    private String content;
    private String handleStatus;
    private String claimerId;
    /** 认领人姓名（展示用，不落库） */
    @TableField(exist = false)
    private String claimerName;
    /** 需求名称/任务名称（展示用，不落库） */
    @TableField(exist = false)
    private String demandName;
    @TableField(exist = false)
    private String jobName;
    private LocalDateTime claimTime;
    private LocalDateTime closeTime;
}
