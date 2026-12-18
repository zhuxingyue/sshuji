package com.company.sdp.module.result.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 采集结果表元数据：需求 ↔ 结果表 1:1。
 * table_name 为规则生成的物理表名，display_name 为需求填写的表名（仅描述）。
 */
@Data
@TableName("result_table_meta")
public class ResultTableMeta {

    @TableId(type = IdType.INPUT)
    private String metaId;
    private String demandId;
    /** 结果子表键（空串=默认表；子表=采集服务结果表名） */
    private String tableKey;
    /** 数据服务采集结果表名（来源标识） */
    private String sourceTable;
    private String tableName;
    private String displayName;
    private String columnMapping;
    private Long rowCount;
    private String lastBatch;
    private LocalDateTime lastCollectTime;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
