-- =====================================================================
-- 合并「数据治理者」与「数据合规管理员」角色：统一保留历史角色 r_compliance
-- 说明：r_compliance 已按新权限逻辑配置；删除临时新增的 r_governor 角色及示范账号 U_GOVERNOR
-- =====================================================================

-- 若存在挂在 r_governor 下的历史用户，先迁移到 r_compliance 以保持可用
INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT user_id, 'r_compliance' FROM sys_user_role WHERE role_id = 'r_governor';

DELETE FROM sys_user_role WHERE role_id = 'r_governor';
DELETE FROM sys_role_permission WHERE role_id = 'r_governor';
DELETE FROM sys_role WHERE role_id = 'r_governor';

-- 统一角色名称与描述（保留历史角色 ID / ROLE_COMPLIANCE 编码）
UPDATE sys_role
SET role_name = '数据治理者',
    description = '只读采集需求；查看与导出采集结果；维护脱敏规则；查看审计日志'
WHERE role_id = 'r_compliance';

-- 清理临时示范治理账号（保留历史 compliance 账号）
DELETE FROM sys_user_role WHERE user_id = 'U_GOVERNOR';
DELETE FROM sys_user WHERE user_id = 'U_GOVERNOR';

-- 确保 r_compliance 权限保持新的主业务线逻辑
DELETE FROM sys_role_permission WHERE role_id = 'r_compliance';
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_compliance', 'p_demand_view'),
('r_compliance', 'p_result_view'),
('r_compliance', 'p_result_export'),
('r_compliance', 'p_compliance_view'),
('r_compliance', 'p_compliance_manage'),
('r_compliance', 'p_audit_view');
