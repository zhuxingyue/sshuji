-- =====================================================================
-- 采集中 / 已完成需求「新增字段」审核申请：
--   提交申请时需求状态暂置为待审核（记录原状态 prev_status）；
--   审核通过后将新字段并入当前版本映射并补充结果表列；
--   审核通过/驳回后需求状态回到原状态（采集中/已完成）。
--   待审核期间不影响正在执行的采集任务（采集仅读取当前版本已有映射）。
-- =====================================================================

CREATE TABLE IF NOT EXISTS demand_field_add (
  request_id   VARCHAR(32)  NOT NULL COMMENT '申请ID',
  demand_id    VARCHAR(32)  NOT NULL COMMENT '需求ID',
  table_key    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '结果子表键（空=默认表）',
  fields_json  TEXT         NOT NULL COMMENT '新增字段定义（JSON 数组）',
  status       VARCHAR(16)  NOT NULL DEFAULT '待审核' COMMENT '待审核/已通过/已驳回',
  prev_status  VARCHAR(16)  NOT NULL COMMENT '提交前需求状态（采集中/已完成）',
  submitter_id VARCHAR(32)  DEFAULT NULL COMMENT '提交人',
  submit_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '提交时间',
  approver_id  VARCHAR(32)  DEFAULT NULL COMMENT '审核人',
  approve_time DATETIME(3)  DEFAULT NULL COMMENT '审核时间',
  opinion      VARCHAR(500) DEFAULT NULL COMMENT '审核意见',
  PRIMARY KEY (request_id),
  KEY idx_demand_status (demand_id, status),
  KEY idx_demand_time (demand_id, submit_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='需求字段新增审核申请';
