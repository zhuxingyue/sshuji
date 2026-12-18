package com.company.sdp.module.result.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("export_record")
public class ExportRecord {

    @TableId(type = IdType.INPUT)
    private String exportId;
    private String demandId;
    private String userId;
    /** 导出登记用途：内部分析/报表统计/模型训练/对外服务/二次交易 */
    private String purpose;
    /** 本次共享范围：仅本人/部门内/跨部门/对外共享 */
    private String shareScope;
    /** 本次导出是否涉及数据出境：0=否 1=是 */
    private Integer crossBorder;
    /** 本次导出涉及的最高数据分级（未命中分级规则时为空） */
    private String maxLevel;
    private Integer rowCount;
    private String fileKey;
    private String status;
    private LocalDateTime expireTime;
    private LocalDateTime createTime;
}
