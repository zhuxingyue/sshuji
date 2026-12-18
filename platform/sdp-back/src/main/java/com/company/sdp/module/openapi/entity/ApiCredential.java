package com.company.sdp.module.openapi.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 开放 API 凭据（FR-06）：API Key + HMAC-SHA256 签名，app_secret 加密存储。
 */
@Data
@TableName("api_credential")
public class ApiCredential {

    @TableId(value = "app_key", type = IdType.INPUT)
    private String appKey;
    private String appName;
    private String appSecret;
    private String ownerId;
    private Integer limitQps;
    private Long quota;
    private Long quotaUsed;
    private String status;
    private LocalDateTime expireTime;
    private LocalDateTime createTime;

    /** 仅创建/重置密钥时一次性返回明文，不落库。 */
    @TableField(exist = false)
    private String appSecretPlain;
}
