package com.company.sdp.module.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 迭代三 FR-05：Agent 执行轨迹（append-only，落业务库不分区）。
 * 一次 trace 含多个阶段，行级明细用 trace_step_id 作主键、seq 保证回放顺序。
 */
@Data
@TableName("agent_trace")
public class AgentTrace {

    @TableId(value = "trace_step_id", type = IdType.AUTO)
    private Long traceStepId;

    private String traceId;
    private Integer seq;
    private String stage;
    private String demandId;
    /** 入参快照引用（需求版本等，只存引用不存正文） */
    private String inputRef;
    private String promptVersion;
    private String skillVersion;
    private String model;
    private Integer tokens;
    /** 输出引用（草稿ID/结果引用） */
    private String outputRef;
    /** V27 迁移列名为 created_time（与实体默认驼峰映射 create_time 不同），必须显式指定 */
    @TableField("created_time")
    private LocalDateTime createTime;
}
