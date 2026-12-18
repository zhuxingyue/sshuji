package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("approval_flow")
public class ApprovalFlow {

    @TableId(type = IdType.INPUT)
    private String flowId;
    private String bizType;
    private String flowName;
    private String nodeConfig;
    private Integer version;
    private String status;
    private LocalDateTime createTime;
}
