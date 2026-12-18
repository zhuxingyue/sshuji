-- =====================================================================
-- 脱敏规则增加创建人字段
-- =====================================================================

ALTER TABLE desensitize_rule
  ADD COLUMN owner_id VARCHAR(32) DEFAULT NULL COMMENT '创建人' AFTER status;

-- 历史规则归管理员（内置规则）
UPDATE desensitize_rule SET owner_id = 'U_ADMIN' WHERE owner_id IS NULL;
