package com.company.sdp.module.m2source.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class SourceDTO {

    @NotBlank(message = "数据源名称不能为空")
    private String sourceName;

    @NotBlank(message = "数据源类型不能为空")
    private String sourceType;

    /** 连接配置：标准为 JSON 对象；兼容历史/外部调用提交 JSON 字符串，由服务层统一解析。 */
    @NotNull(message = "连接配置不能为空")
    private Object connConfig;

    /** 迭代五 M4.5：凭证引用（credentialId）；为空时兼容旧 connConfig 内联凭据 */
    private String credentialRef;

    /** 迭代五 M4.5：默认采集参数（可选，仅允许类型 bindingKeys 内的键） */
    private Object defaultConfig;

    @Min(value = 1, message = "每秒请求数至少为 1")
    @Max(value = 1000, message = "每秒请求数过大")
    private Integer rateLimit = 5;

    @Min(value = 0, message = "最小访问间隔不能为负")
    private Integer minInterval = 3;

    private String status = "启用";
}
