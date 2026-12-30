package com.company.sdp.module.m2source.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CollectionServiceNodeDTO {

    @NotBlank(message = "节点名称不能为空")
    private String nodeName;

    @NotBlank(message = "节点地址不能为空")
    private String baseUrl;

    private Integer weight = 100;

    private String status = "启用";

    private Integer sortNo = 0;

    private String remark;
}
