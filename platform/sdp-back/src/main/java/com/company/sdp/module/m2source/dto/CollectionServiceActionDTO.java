package com.company.sdp.module.m2source.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class CollectionServiceActionDTO {

    @NotBlank(message = "功能编码不能为空")
    private String actionCode;

    @NotBlank(message = "功能名称不能为空")
    private String actionName;

    private String description;

    @NotBlank(message = "触发接口路径不能为空")
    private String endpoint;

    private String statusPath;

    /** GET / POST / PUT / PATCH / DELETE */
    private String httpMethod = "GET";

    /** QUERY / BODY（非 GET 时生效；BODY 以 JSON 请求体发送） */
    private String paramLocation = "QUERY";

    private Boolean statusOnly = false;

    private Integer waitTimeoutSeconds;

    private Integer pollIntervalSeconds;

    private List<ParamDef> params = new ArrayList<>();

    private List<ResultTableDef> resultTables = new ArrayList<>();

    private String status = "启用";

    private Integer sortNo = 0;

    @Data
    public static class ParamDef {
        private String name;
        private String label;
        private String type = "text";
        private String placeholder;
        private String defaultValue;
        private Boolean required = false;
        private List<String> options;
    }

    @Data
    public static class ResultTableDef {
        private String table;
        private String name;
        private String incrementalColumn;
    }
}
