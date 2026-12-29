package com.company.sdp.module.m2source.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("data_source")
public class DataSourceEntity {

    @TableId(type = IdType.INPUT)
    private String sourceId;
    private String sourceName;
    private String sourceType;
    private String connConfig;
    /** 迭代五 M4.5：默认采集参数（JSON，可被需求绑定覆盖） */
    private String defaultConfig;
    /** 配置版本（四层结构变更递增） */
    private Integer configVersion;
    private String credentialRef;
    private String authBasis;
    private Integer rateLimit;
    private Integer minInterval;
    /** FR-08 Robots 遵从：robots.txt 地址（网页类数据源自动推导） */
    private String robotsUrl;
    /** Robots 校验结果：未校验/允许/禁止/不适用 */
    private String robotsResult;
    /** Robots 校验摘要（命中的规则与抓取地址） */
    private String robotsDetail;
    private LocalDateTime robotsCheckedTime;
    private String healthStatus;
    private LocalDateTime lastProbeTime;
    private String ownerId;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer isDeleted;

    /** 非表字段：创建人姓名（列表/详情展示用） */
    @TableField(exist = false)
    private String ownerName;

    /** 非表字段：关联凭证摘要（credentialId/name/authType/maskedAccount，不含密文） */
    @TableField(exist = false)
    private java.util.Map<String, Object> credentialSummary;
}
