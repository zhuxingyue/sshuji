-- =====================================================================
-- 多结果表改造（方案二 + 2A）：
--   一个数据服务可勾选多个采集结果表；需求 ↔ 结果表 1:N
--   默认表 table_key='' 保持旧路径 r_<demandId>；子表 table_key=<采集结果表名>
-- =====================================================================

ALTER TABLE result_table_meta
  DROP INDEX uk_demand,
  MODIFY COLUMN meta_id VARCHAR(64) NOT NULL COMMENT '元数据ID（默认表=demand_id；子表=demand_id__table_key）',
  ADD COLUMN table_key VARCHAR(64) NOT NULL DEFAULT '' COMMENT '结果子表键（默认表为空串）' AFTER demand_id,
  ADD COLUMN source_table VARCHAR(128) DEFAULT NULL COMMENT '数据服务采集结果表名（来源标识）' AFTER table_key,
  ADD KEY idx_demand_tkey (demand_id, table_key);

ALTER TABLE field_mapping
  ADD COLUMN table_key VARCHAR(64) NOT NULL DEFAULT '' COMMENT '所属结果子表键（空=默认/单表）' AFTER source_field,
  DROP INDEX uk_demand_ver_field,
  ADD UNIQUE KEY uk_demand_ver_field (demand_id, version, table_key, result_field);

ALTER TABLE watermark_store
  ADD COLUMN wm_key VARCHAR(128) NOT NULL DEFAULT '' COMMENT '水位键：job_id（默认表）或 job_id::table_key' FIRST,
  ADD COLUMN table_key VARCHAR(64) NOT NULL DEFAULT '' COMMENT '结果子表键（默认表为空串）' AFTER demand_id;
UPDATE watermark_store SET wm_key = job_id WHERE wm_key = '';
ALTER TABLE watermark_store
  DROP PRIMARY KEY,
  ADD PRIMARY KEY (wm_key);

ALTER TABLE result_dedup
  MODIFY COLUMN demand_id VARCHAR(64) NOT NULL COMMENT '去重范围：demand_id（默认表）或 demand_id:table_key';
