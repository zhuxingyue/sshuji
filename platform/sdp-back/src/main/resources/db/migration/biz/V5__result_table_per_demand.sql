-- =====================================================================
-- 按需求分表：需求 ↔ 采集结果表 1:1
-- 需求上记录「采集结果表名」仅作描述；实际物理表名由规则生成（r_<demandId 小写>）
-- =====================================================================

ALTER TABLE collect_demand
  ADD COLUMN result_table_name VARCHAR(128) DEFAULT NULL COMMENT '采集结果表名（描述，仅记录）' AFTER source_config;

CREATE TABLE IF NOT EXISTS result_table_meta (
  meta_id           VARCHAR(32)  NOT NULL COMMENT '元数据ID（= demand_id，1:1）',
  demand_id         VARCHAR(32)  NOT NULL COMMENT '需求ID',
  table_name        VARCHAR(64)  NOT NULL COMMENT '实际物理表名（规则生成）',
  display_name      VARCHAR(128) DEFAULT NULL COMMENT '需求填写的结果表名（描述）',
  column_mapping    TEXT         DEFAULT NULL COMMENT '字段映射 JSON：[{resultField,column,dataType}]',
  row_count         BIGINT       NOT NULL DEFAULT 0 COMMENT '累计行数（含历史回填）',
  last_batch        VARCHAR(32)  DEFAULT NULL,
  last_collect_time DATETIME(3)  DEFAULT NULL,
  status            VARCHAR(16)  NOT NULL DEFAULT '启用',
  create_time       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (meta_id),
  UNIQUE KEY uk_demand (demand_id),
  UNIQUE KEY uk_table (table_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='采集结果表元数据';
