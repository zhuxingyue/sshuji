package com.company.sdp.module.quality.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("quality_rule")
public class QualityRule {

    @TableId(type = IdType.INPUT)
    private String ruleId;
    private String demandId;
    private String fieldName;
    private String ruleType;
    private String ruleExpr;
    private String action;
    private BigDecimal weight;
    private String status;
    private LocalDateTime createTime;
}
