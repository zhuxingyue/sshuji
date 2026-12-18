-- =====================================================================
-- 迭代二（FR-09 质量治理）：quality_result 支持批次隔离与复算
-- =====================================================================

ALTER TABLE quality_result
  ADD COLUMN isolate_status VARCHAR(16) NOT NULL DEFAULT '正常' COMMENT '正常/已隔离/已放行' AFTER batch_passed,
  ADD COLUMN recomputed_at DATETIME(3) DEFAULT NULL COMMENT '最近复算时间' AFTER isolate_status,
  ADD COLUMN rule_detail JSON DEFAULT NULL COMMENT '规则维度评分明细' AFTER recomputed_at;

-- 迭代二（链路追踪）：执行日志补充各阶段耗时（毫秒）
ALTER TABLE job_exec_log
  ADD COLUMN fetch_ms INT DEFAULT NULL COMMENT '数据拉取耗时' AFTER error_msg,
  ADD COLUMN transform_ms INT DEFAULT NULL COMMENT '字段映射与去重耗时' AFTER fetch_ms,
  ADD COLUMN write_ms INT DEFAULT NULL COMMENT '结果入库耗时' AFTER transform_ms,
  ADD COLUMN quality_ms INT DEFAULT NULL COMMENT '质量评分耗时' AFTER write_ms;
