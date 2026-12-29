-- =====================================================================
-- 迭代五 M4.5 批次二（FR-03）：任务执行日志补充源标识，便于多源任务排障与回放
-- =====================================================================

ALTER TABLE job_exec_log
  ADD COLUMN demand_source_id VARCHAR(32) DEFAULT NULL COMMENT '需求数据源绑定ID' AFTER demand_id,
  ADD COLUMN source_key VARCHAR(64) DEFAULT NULL COMMENT '需求内数据源键' AFTER demand_source_id,
  ADD COLUMN source_id VARCHAR(32) DEFAULT NULL COMMENT '数据源ID（冗余）' AFTER source_key;
