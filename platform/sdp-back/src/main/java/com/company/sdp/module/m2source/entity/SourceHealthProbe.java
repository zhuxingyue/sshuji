package com.company.sdp.module.m2source.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("source_health_probe")
public class SourceHealthProbe {

    @TableId(type = IdType.AUTO)
    private Long probeId;
    private String sourceId;
    private LocalDateTime probeTime;
    private String status;
    private Integer latencyMs;
    private String message;
}
