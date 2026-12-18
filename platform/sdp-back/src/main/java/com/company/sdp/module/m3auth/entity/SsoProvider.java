package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 迭代二：企业 SSO 提供方（可插拔 OIDC/SAML），client_secret 加密存储且仅允许写入。
 */
@Data
@TableName("sso_provider")
public class SsoProvider {

    @TableId(value = "provider_id", type = IdType.INPUT)
    private String providerId;
    private String providerName;
    private String providerType;
    private String issuer;
    private String clientId;
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String clientSecret;
    private String config;
    private Integer enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    @TableField(exist = false)
    private Map<String, Object> configMap;
}
