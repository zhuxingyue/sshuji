package com.company.sdp.module.m2credential.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 凭证摘要视图：只返回脱敏配置与摘要，永不回传明文。
 */
@Data
public class CredentialView {

    private String credentialId;
    private String credentialName;
    private String authType;
    private String authTypeLabel;
    private String status;
    private String description;
    private Map<String, Object> secretConfig;
    private String maskedAccount;
    private long referencedCount;
    private LocalDateTime expireTime;
    private LocalDateTime lastCheckTime;
    private LocalDateTime lastUsedTime;
    private String ownerId;
    private String ownerName;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
