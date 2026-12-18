package com.company.sdp.module.m1demand.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("collect_demand_history")
public class DemandHistory {

    @TableId(type = IdType.AUTO)
    private Long historyId;
    private String demandId;
    private Integer version;
    /** 具体动作（需求登记/编辑提交/关联数据源/审核通过/审核驳回/需求变更/新增字段提交/新增字段通过/新增字段驳回/需求归档） */
    private String action;
    private String fromStatus;
    private String toStatus;
    private String remark;
    private String snapshot;
    private String operatorId;
    /** 非表字段：操作人姓名（详情展示用） */
    @TableField(exist = false)
    private String operatorName;
    private LocalDateTime createTime;
}
