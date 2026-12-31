-- =====================================================================
-- 目标字段（业务口径）扩容至 255：
-- 1) field_mapping.result_field：目标字段允许直接使用较长的业务含义文本（同结果表内唯一、跨表可重名）
-- 2) 脱敏规则 / 质量规则 / 血缘字段名同步扩容，避免长目标字段写入时「Data too long」被截断或报错
-- 3) 物理列名仍取源字段（≤64），不受本次扩容影响
-- =====================================================================

ALTER TABLE field_mapping
  MODIFY COLUMN result_field VARCHAR(255) NOT NULL COMMENT '目标字段（业务口径，默认等同业务含义）';

ALTER TABLE desensitize_rule
  MODIFY COLUMN field_name VARCHAR(255) NOT NULL COMMENT '字段名（物理列名优先，其次目标字段）';

ALTER TABLE quality_rule
  MODIFY COLUMN field_name VARCHAR(255) DEFAULT NULL COMMENT '字段名（目标字段）';

ALTER TABLE data_lineage
  MODIFY COLUMN src_field VARCHAR(255) DEFAULT NULL,
  MODIFY COLUMN dst_field VARCHAR(255) DEFAULT NULL,
  MODIFY COLUMN field_name VARCHAR(255) DEFAULT NULL COMMENT '兼容旧口径';
