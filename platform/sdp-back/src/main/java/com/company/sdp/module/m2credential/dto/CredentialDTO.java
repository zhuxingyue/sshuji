package com.company.sdp.module.m2credential.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class CredentialDTO {

    @NotBlank(message = "凭证名称不能为空")
    private String credentialName;

    @NotBlank(message = "认证类型不能为空")
    private String authType;

    /** 凭证配置：敏感字段提交明文，回显为 ******；更新时 ****** 保留旧密文。 */
    @NotNull(message = "凭证配置不能为空")
    private Object secretConfig;

    private String description;

    private String status = "启用";

    private LocalDateTime expireTime;
}
