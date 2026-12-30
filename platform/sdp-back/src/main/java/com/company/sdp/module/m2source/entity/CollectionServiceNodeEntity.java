package com.company.sdp.module.m2source.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 采集服务节点池：同构多实例的地址、权重、启停与最近探测结果。
 */
@Data
@TableName("collection_service_node")
public class CollectionServiceNodeEntity {

    @TableId(type = IdType.INPUT)
    private String nodeId;
    private String nodeName;
    private String baseUrl;
    private Integer weight;
    private String status;
    private Integer sortNo;
    private String remark;
    private LocalDateTime lastProbeTime;
    private Boolean lastProbeOk;
    private Integer lastLatencyMs;
    private String lastError;
    private String ownerId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
