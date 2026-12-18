-- =====================================================================
-- 需求登记「数据源」改为选填：未选数据源的需求允许保存，相关列置空
-- =====================================================================

ALTER TABLE collect_demand
  MODIFY COLUMN source_id VARCHAR(32) NULL COMMENT '关联数据源（选填，可后补）',
  MODIFY COLUMN source_type VARCHAR(16) NULL COMMENT 'DB/API/FILE/WEB（未关联数据源时为空）';
