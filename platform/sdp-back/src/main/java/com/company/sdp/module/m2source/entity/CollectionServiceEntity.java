package com.company.sdp.module.m2source.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 数据服务（采集服务）配置：原 CollectionServiceCatalog 中的“平台”维度，改为页面可维护。
 */
@Data
@TableName("collection_service")
public class CollectionServiceEntity {

    @TableId(type = IdType.INPUT)
    private String serviceId;
    private String serviceCode;
    private String serviceName;
    private String description;
    private String status;
    private Integer sortNo;
    private String ownerId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
