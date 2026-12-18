-- =====================================================================
-- 需求登记字段清单「源字段」改为选填：允许 field_mapping.source_field 为空
-- =====================================================================

ALTER TABLE field_mapping
  MODIFY COLUMN source_field VARCHAR(128) NULL COMMENT '源字段或路径表达式（选填）';
