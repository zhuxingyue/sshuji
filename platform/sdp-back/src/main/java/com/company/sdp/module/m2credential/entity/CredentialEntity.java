package com.company.sdp.module.m2credential.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 出站凭证中心实体（迭代五 M4.5 credential-vault）：
 * secret_config 中敏感字段以 ENC(...) 存储，明文仅存在于内存。
 */
@Data
@TableName("credential")
public class CredentialEntity {

    @TableId(type = IdType.INPUT)
    private String credentialId;
    private String tenantId;
    private String credentialName;
    private String authType;
    private String secretConfig;
    private String description;
    private String ownerId;
    private String status;
    private LocalDateTime expireTime;
    private LocalDateTime lastCheckTime;
    private LocalDateTime lastUsedTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer isDeleted;
}
