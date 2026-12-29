package com.company.sdp.module.m8schedule.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

@Data
public class JobDTO {

    @NotBlank(message = "需求不能为空")
    private String demandId;

    /** 多源绑定：指定要采集的数据源绑定（单绑定可空，多绑定必填） */
    private String demandSourceId;

    @NotBlank(message = "任务名称不能为空")
    private String jobName;

    /** Quartz Cron（6/7 位），如 0 0/10 * * * ? */
    @NotBlank(message = "调度表达式不能为空")
    private String cronExpr;

    /** 前置任务（DAG），全部成功后才执行 */
    private List<String> dependsOn;

    private Integer retryTimes = 3;
    private Integer retryInterval = 60;
    private Integer timeout = 300;
    private Integer concurrency = 1;
    private String notifyUrl;
    private String execTypeDefault = "manual";
    /** 任务状态：新建未传时由服务层默认设为「停用」 */
    private String jobStatus;
}
