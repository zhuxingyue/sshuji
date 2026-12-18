package com.company.sdp.module.m1demand.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 需求变更（已关联数据源/任务时）：仅允许更换数据源或任务，不重新审核。
 */
@Data
public class DemandChangeDTO {

    @NotBlank(message = "变更后必须关联数据源")
    private String sourceId;

    /** 关联任务（选填）：仅可在该需求已有任务中选择 */
    private String jobId;
}
