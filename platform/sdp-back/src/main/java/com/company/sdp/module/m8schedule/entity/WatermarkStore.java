package com.company.sdp.module.m8schedule.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("watermark_store")
public class WatermarkStore {

    /** 水位键：jobId（默认表）或 jobId::tableKey（多结果表子表） */
    @TableId(type = IdType.INPUT)
    private String wmKey;
    private String jobId;
    private String demandId;
    /** 结果子表键（空串=默认表） */
    private String tableKey;
    private String watermark;
    private String watermarkType;
    private String batchNo;
    private LocalDateTime updateTime;
}
