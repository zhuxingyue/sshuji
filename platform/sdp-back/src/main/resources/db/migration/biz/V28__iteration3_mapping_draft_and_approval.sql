-- =====================================================================
-- 迭代三 P1-W3/W4：
-- 1) 字段映射草稿表（审批前不写 field_mapping，避免污染已生效映射）
-- 2) FR-11 审批流补齐：脚本准入（V3 已种，IGNORE 幂等）+ 字段映射准入
-- =====================================================================

CREATE TABLE IF NOT EXISTS agent_mapping_draft (
  draft_id      VARCHAR(32)  NOT NULL COMMENT '映射草稿ID',
  demand_id     VARCHAR(32)  NOT NULL COMMENT '需求ID',
  trace_id      VARCHAR(64)  DEFAULT NULL COMMENT 'Agent 链路追踪ID',
  items_json    MEDIUMTEXT   NOT NULL COMMENT '规范化后的映射项（JSON 数组）',
  content_hash  CHAR(64)     NOT NULL COMMENT '映射内容 SHA-256（demand_id + content_hash 幂等）',
  issue_count   INT          NOT NULL DEFAULT 0 COMMENT '校验问题数',
  status        VARCHAR(16)  NOT NULL DEFAULT '草稿' COMMENT '草稿/待审批/已通过/已驳回',
  submit_time   DATETIME(3)  DEFAULT NULL COMMENT '提交审批时间',
  approver_id   VARCHAR(32)  DEFAULT NULL COMMENT '审批人ID',
  approver_name VARCHAR(64)  DEFAULT NULL COMMENT '审批人姓名',
  approve_time  DATETIME(3)  DEFAULT NULL COMMENT '审批时间',
  opinion       VARCHAR(512) DEFAULT NULL COMMENT '审批意见',
  create_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (draft_id),
  UNIQUE KEY uk_demand_hash (demand_id, content_hash),
  KEY idx_demand_time (demand_id, create_time),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 字段映射草稿';

-- FR-11 审批流：脚本准入（V3 已初始化，这里兜底幂等）与字段映射准入
INSERT IGNORE INTO approval_flow (flow_id, biz_type, flow_name, node_config, version, status) VALUES
('flow_script', 'SCRIPT', '脚本准入审批', '{"nodes":[{"node":"FIRST","role":"ROLE_AUDITOR","name":"脚本审核"}]}', 1, '启用'),
('flow_mapping', 'MAPPING', '字段映射准入审批', '{"nodes":[{"node":"FIRST","role":"ROLE_AUDITOR","name":"映射审核"}]}', 1, '启用');
