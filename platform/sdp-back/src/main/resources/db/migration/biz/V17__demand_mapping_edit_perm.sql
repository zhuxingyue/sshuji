-- =====================================================================
-- 技术映射补全权限：采集执行者/管理者可为审核通过后的需求补全字段源映射
-- =====================================================================

INSERT IGNORE INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_demand_mapping_edit', 'demand:mapping_edit', '补全技术映射', 'FUNC', 'ALL');

INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_admin', 'p_demand_mapping_edit'),
('r_executor', 'p_demand_mapping_edit');
