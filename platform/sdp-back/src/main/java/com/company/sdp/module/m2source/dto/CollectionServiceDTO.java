package com.company.sdp.module.m2source.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CollectionServiceDTO {

    @NotBlank(message = "服务编码不能为空")
    private String serviceCode;

    @NotBlank(message = "服务名称不能为空")
    private String serviceName;

    private String description;

    private String status = "启用";

    private Integer sortNo = 0;
}
