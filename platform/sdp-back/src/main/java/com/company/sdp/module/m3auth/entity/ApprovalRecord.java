package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("approval_record")
public class ApprovalRecord {

    @TableId(type = IdType.INPUT)
    private String recordId;
    private String flowId;
    private String bizType;
    private String bizId;
    private String node;
    private String approverId;
    private String approverName;
    private String action;
    private String opinion;
    private Integer highRiskConfirm;
    private LocalDateTime opTime;
}
