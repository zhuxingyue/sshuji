package com.company.sdp.module.m1demand.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 需求附件：登记草稿态 demand_id 为空、以 draft_key 关联，需求提交后回填 demand_id。
 */
@Data
@TableName("demand_attachment")
public class DemandAttachment {

    @TableId(type = IdType.INPUT)
    private String attachmentId;
    private String demandId;
    private String draftKey;
    /** 用途：attachment=需求附件，image=富文本内嵌图片 */
    private String purpose;
    private String fileName;
    private String fileKey;
    private String contentType;
    private Long fileSize;
    private String uploaderId;
    private LocalDateTime createTime;
    @TableLogic
    private Integer isDeleted;
}
