-- =====================================================================
-- 迭代四 M4.1 批次二（蓝图 ai-result-ingest）：
-- 1) result_ingest_record：平台唯一受控入库入口 IngestService 的入库台账
--    - 结果包正式契约（schema/rows/watermarkHint/artifact sha256+bytes+expiresAt）
--    - 幂等键 (trace_id, artifact_sha256, table_key)：重复提交不重复写入
--    - 来源标注 exec_type（AI/沙箱 = ai_generated）、source_type、操作人归属
--    - 状态 PROCESSING / SUCCEEDED / FAILED（失败可重试，成功重复提交返回 duplicate）
-- 2) 新增表带 tenant_id（默认租户，为 M11 多租户底座预留）
-- =====================================================================

CREATE TABLE IF NOT EXISTS result_ingest_record (
  ingest_id           VARCHAR(32)  NOT NULL COMMENT '入库记录ID（ING*）',
  tenant_id           VARCHAR(32)  NOT NULL DEFAULT 'default' COMMENT '租户ID（预留，默认租户）',
  demand_id           VARCHAR(32)  NOT NULL COMMENT '需求ID',
  job_id              VARCHAR(64)  DEFAULT NULL COMMENT '任务ID（外部结果包可为空，入库时回退 INGEST）',
  batch_no            VARCHAR(64)  DEFAULT NULL COMMENT '批次号',
  trace_id            VARCHAR(64)  NOT NULL COMMENT '链路追踪ID（幂等键之一）',
  artifact_sha256     CHAR(64)     NOT NULL DEFAULT '' COMMENT '产物/内容 SHA-256（幂等键之一）',
  table_key           VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '结果表键（默认表为空串，幂等键之一）',
  exec_type           VARCHAR(32)  NOT NULL DEFAULT 'ai_generated' COMMENT '执行来源：manual/ai_generated/custom_script/api_config',
  source_type         VARCHAR(32)  DEFAULT NULL COMMENT '数据源类型：DB/API/FILE/SERVICE/AI_SCRIPT',
  status              VARCHAR(16)  NOT NULL DEFAULT 'PROCESSING' COMMENT 'PROCESSING/SUCCEEDED/FAILED',
  total_rows          INT          NOT NULL DEFAULT 0 COMMENT '写入结果行数',
  valid_rows          INT          NOT NULL DEFAULT 0 COMMENT '校验通过行数',
  invalid_rows        INT          NOT NULL DEFAULT 0 COMMENT '校验异常行数（row_status=异常）',
  duplicate_rows      INT          NOT NULL DEFAULT 0 COMMENT '去重跳过行数',
  quality_score       DECIMAL(5,2) DEFAULT NULL COMMENT '质量评分',
  quality_passed      TINYINT(1)   DEFAULT NULL COMMENT '质量是否达标',
  watermark           VARCHAR(128) DEFAULT NULL COMMENT '结果包水位提示/生效水位',
  artifact_bytes      BIGINT       DEFAULT NULL COMMENT '产物字节数',
  artifact_expires_at DATETIME(3)  DEFAULT NULL COMMENT '产物过期时间（TTL 回收口径）',
  error_message       VARCHAR(512) DEFAULT NULL COMMENT '失败原因',
  operator_id         VARCHAR(32)  DEFAULT NULL COMMENT '提交人ID',
  create_time         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (ingest_id),
  UNIQUE KEY uk_ingest_idem (trace_id, artifact_sha256, table_key),
  KEY idx_demand_time (demand_id, create_time),
  KEY idx_status_time (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='结果包受控入库台账（IngestService 唯一入口）';
