package com.company.sdp.module.m1demand.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("collect_demand")
public class CollectDemand {

    @TableId(type = IdType.INPUT)
    private String demandId;
    private String demandName;
    private String sourceId;
    private String sourceType;
    /** 关联任务（业务主线：需求 ↔ 任务；变更可更换，不重新审核）；允许置空以解除任务关联 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String jobId;
    private String sourceConfig;
    /** 采集结果表名（需求填写，仅作为表描述记录；物理表名由规则生成） */
    private String resultTableName;
    private String fieldList;
    private Integer priority;
    private String ownerId;
    private String status;
    private String authBasis;
    /** 允许用途（逗号分隔），空=不限制；导出用途必须在允许范围内 */
    private String usageLimit;
    /** 共享范围上限：仅本人/部门内/跨部门/对外共享 */
    private String shareScope;
    /** 是否涉及数据出境：0=否 1=是 */
    private Integer crossBorder;
    /** 数据出境安全评估：未评估/待评估/已通过/未通过 */
    private String crossBorderStatus;
    /** 出境评估结论与依据 */
    private String crossBorderNote;
    private String remark;
    /** 需求说明富文本（HTML，入库前已白名单清洗） */
    @TableField("description_html")
    private String descHtml;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer isDeleted;

    /** 非表字段：该需求已创建的采集任务数（列表页据此展示「任务」操作） */
    @TableField(exist = false)
    private Integer jobCount;

    /** 非表字段：创建人姓名（列表/详情展示用） */
    @TableField(exist = false)
    private String ownerName;

    /** 非表字段：当前版本技术映射是否完整（所有字段已配置源字段或默认值） */
    @TableField(exist = false)
    private Boolean mappingComplete;

    /** 非表字段：待补全源字段的字段数量 */
    @TableField(exist = false)
    private Integer missingMappingCount;
}
