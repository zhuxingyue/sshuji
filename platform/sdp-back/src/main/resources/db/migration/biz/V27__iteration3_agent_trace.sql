-- =====================================================================
-- 迭代三 FR-05：Agent 独立服务执行轨迹表（append-only，存业务库、不分区）
-- 字段口径沿用《Phase2-智能体编排方案》6.2 定稿；AI 侧新增表仅此一张
-- =====================================================================

CREATE TABLE IF NOT EXISTS agent_trace (
  trace_step_id  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '轨迹步骤ID（主键）',
  trace_id       VARCHAR(64)  NOT NULL COMMENT '一次生成链路追踪ID（一次 trace 多行）',
  seq            TINYINT      NOT NULL COMMENT '阶段序号，保证回放顺序',
  stage          VARCHAR(32)  NOT NULL COMMENT '阶段：RECEIVE/PARSE/SCRIPT/MAPPING/STRUCTURE/APPROVAL/DONE',
  demand_id      VARCHAR(32)  DEFAULT NULL COMMENT '关联需求ID',
  input_ref      VARCHAR(255) DEFAULT NULL COMMENT '入参快照引用（需求版本等，仅存引用不存正文）',
  prompt_version VARCHAR(64)  DEFAULT NULL COMMENT '提示词版本引用（内容由 Harness 侧管理）',
  skill_version  VARCHAR(64)  DEFAULT NULL COMMENT '技能版本引用',
  model          VARCHAR(64)  DEFAULT NULL COMMENT '模型标识',
  tokens         INT          NOT NULL DEFAULT 0 COMMENT '本步骤消耗 Token',
  output_ref     VARCHAR(255) DEFAULT NULL COMMENT '输出引用（草稿ID/结果引用）',
  created_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (trace_step_id),
  KEY idx_trace (trace_id),
  KEY idx_demand_time (demand_id, created_time),
  KEY idx_stage (stage)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI Agent 执行轨迹（append-only）';
