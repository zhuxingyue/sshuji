package com.company.sdp.module.m1demand.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 需求-数据源绑定（demand_source）：一个需求可 1:N 绑定多个数据源，
 * 每条绑定含 source_key、采集参数/变量值与排序，执行按绑定源隔离。
 */
@Data
@TableName("demand_source")
public class DemandSource {

    @TableId(type = IdType.INPUT)
    private String demandSourceId;
    private String tenantId;
    private String demandId;
    private String sourceId;
    private String sourceKey;
    /** 绑定层采集参数与业务变量值（JSON） */
    private String sourceConfig;
    private Integer sortNo;
    /** 启用 / 停用 */
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
