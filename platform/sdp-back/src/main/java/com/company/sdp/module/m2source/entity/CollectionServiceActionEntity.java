package com.company.sdp.module.m2source.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 数据服务功能（接口）配置：原 CollectionServiceCatalog.ActionDef + CollectionResultTables 的库表化配置。
 */
@Data
@TableName("collection_service_action")
public class CollectionServiceActionEntity {

    @TableId(type = IdType.INPUT)
    private String actionId;
    private String serviceId;
    private String actionCode;
    private String actionName;
    private String description;
    private String endpoint;
    private String statusPath;
    private String httpMethod;
    private String paramLocation;
    private Boolean statusOnly;
    private Integer waitTimeoutSeconds;
    private Integer pollIntervalSeconds;
    private String paramsJson;
    private String resultTablesJson;
    private String status;
    private Integer sortNo;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
