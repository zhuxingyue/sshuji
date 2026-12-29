package com.company.sdp.module.m8schedule.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("collect_job")
public class CollectJob {

    @TableId(type = IdType.INPUT)
    private String jobId;
    private String demandId;
    private String sourceId;
    /** 需求数据源绑定ID（多源 A 方案：一个任务只绑定一条 demand_source） */
    private String demandSourceId;
    /** 需求内数据源键（冗余展示与分表用） */
    private String sourceKey;
    /** 创建人：任务调度操作（编辑/启停/删除/执行）仅本人或管理者可执行 */
    private String ownerId;
    /** 非表字段：创建人姓名（列表/详情展示用） */
    @TableField(exist = false)
    private String ownerName;
    private String jobName;
    private String cronExpr;
    private String dependsOn;
    private Integer concurrency;
    private String jobStatus;
    private Integer retryTimes;
    private Integer retryInterval;
    private Integer timeout;
    private String notifyUrl;
    private String execTypeDefault;
    private String lastExecStatus;
    private LocalDateTime lastExecTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer isDeleted;
}
