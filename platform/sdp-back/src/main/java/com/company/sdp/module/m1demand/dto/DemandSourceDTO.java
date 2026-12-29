package com.company.sdp.module.m1demand.dto;

import lombok.Data;

import java.util.Map;

/**
 * 需求数据源绑定请求：新增可指定 sourceKey/sourceConfig/variables；
 * 更新仅允许修改采集参数/变量/排序/状态（不换源，更换源在无任务时由 sourceId 变更支持）。
 */
@Data
public class DemandSourceDTO {

    private String sourceId;
    private String sourceKey;
    /** 绑定层采集参数（含 variables 时也可通过顶层 variables 传入） */
    private Map<String, Object> sourceConfig;
    /** 业务变量值（名称 -> 值），合并到 sourceConfig.variables */
    private Map<String, Object> variables;
    private Integer sortNo;
    private String status;
}
