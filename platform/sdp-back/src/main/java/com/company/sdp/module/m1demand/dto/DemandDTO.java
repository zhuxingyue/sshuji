package com.company.sdp.module.m1demand.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Data
public class DemandDTO {

    @NotBlank(message = "需求名称不能为空")
    private String demandName;

    /** 数据源（选填）：登记时可不绑定，已选时必须通过数据源授权硬门禁；未关联时按 null 入库 */
    private String sourceId;

    @NotBlank(message = "授权依据不能为空（合规硬门禁）")
    private String authBasis;

    /** 允许用途（多选）：内部分析/报表统计/模型训练/对外服务/二次交易；空表示不限制 */
    private List<String> usageLimit = new ArrayList<>();

    /** 共享范围上限：仅本人/部门内/跨部门/对外共享，未填按「部门内」 */
    private String shareScope;

    /** 是否涉及数据出境（出境导出需通过安全评估） */
    private Boolean crossBorder = false;

    @Min(value = 1, message = "优先级范围 1-5")
    @Max(value = 5, message = "优先级范围 1-5")
    private Integer priority = 3;

    private String remark;

    /** 需求说明富文本（HTML），服务端白名单清洗后入库 */
    private String descHtml;

    /** 登记页已上传的附件ID，提交需求后改绑到本需求 */
    private List<String> attachmentIds;

    /** 登记页草稿会话键：富文本内嵌图片按该键批量改绑 */
    private String draftKey;

    /** 采集结果表名（仅作为表描述记录；物理表名按规则生成 r_&lt;demandId&gt;） */
    private String resultTableName;

    /** 采集参数（可覆盖数据源连接配置，如 sql / listPath / path） */
    private Map<String, Object> sourceConfig;

    @Valid
    @NotEmpty(message = "字段清单不能为空")
    private List<FieldItem> fieldList = new ArrayList<>();

    @Data
    public static class FieldItem {
        @NotBlank(message = "目标字段不能为空")
        private String resultField;
        /** 源字段（选填）：留空时采集取值恒为 null，可用默认值补齐 */
        private String sourceField;
        /** 所属结果表（选填）：数据服务多结果表时填采集服务结果表名，单表留空 */
        private String tableKey;
        private String dataType = "字符串";
        private String transformRule;
        private String validateRule;
        private String defaultValue;
        private Boolean isRequired = false;
        private String bizMeaning;
    }
}
