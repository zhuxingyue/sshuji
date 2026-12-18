package com.company.sdp.module.audit.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("audit_log")
public class AuditLog {

    @TableId(type = IdType.AUTO)
    private Long logId;
    private String userId;
    private String username;
    private String module;
    private String action;
    private String bizId;
    private String detail;
    private String ip;
    private LocalDateTime opTime;
    private String traceId;
}
