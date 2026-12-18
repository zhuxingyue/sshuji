package com.company.sdp.module.m1demand.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 需求字段新增审核申请：采集中/已完成需求针对某张结果表新增字段时创建，
 * 审核通过后才并入字段映射并补充物理列。
 */
@Data
@TableName("demand_field_add")
public class DemandFieldAdd {

    @TableId(type = IdType.INPUT)
    private String requestId;
    private String demandId;
    /** 结果子表键（空串=默认表） */
    private String tableKey;
    /** 新增字段定义 JSON 数组（结构与 DemandDTO.FieldItem 一致） */
    private String fieldsJson;
    /** 待审核 / 已通过 / 已驳回 */
    private String status;
    /** 提交前的需求状态（采集中/已完成），审核结束用于回退 */
    private String prevStatus;
    private String submitterId;
    private LocalDateTime submitTime;
    private String approverId;
    private LocalDateTime approveTime;
    private String opinion;
}
