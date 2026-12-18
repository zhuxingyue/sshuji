-- =====================================================================
-- 需求版本流转记录增加动作、原状态、新状态、说明
-- =====================================================================

ALTER TABLE collect_demand_history
  ADD COLUMN action VARCHAR(64) DEFAULT NULL COMMENT '具体动作' AFTER version,
  ADD COLUMN from_status VARCHAR(32) DEFAULT NULL COMMENT '原状态' AFTER action,
  ADD COLUMN to_status VARCHAR(32) DEFAULT NULL COMMENT '新状态' AFTER from_status,
  ADD COLUMN remark VARCHAR(500) DEFAULT NULL COMMENT '说明' AFTER to_status;
