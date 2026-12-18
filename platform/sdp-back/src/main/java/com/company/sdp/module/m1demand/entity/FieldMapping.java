package com.company.sdp.module.m1demand.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("field_mapping")
public class FieldMapping {

    @TableId(type = IdType.INPUT)
    private String mappingId;
    private String demandId;
    private Integer version;
    private String resultField;
    private String sourceField;
    /** 所属结果子表键（空串=默认/单表） */
    private String tableKey;
    private String dataType;
    private String transformRule;
    private String validateRule;
    private String defaultValue;
    private Integer isRequired;
    private String bizMeaning;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
