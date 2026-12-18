-- =====================================================================
-- 采集执行者权限调整：采集需求操作增加「需求变更」权限
-- 1) 为 r_executor 授予 demand:change（p_demand_change）
-- 2) 同步更新采集执行者角色描述
-- =====================================================================

INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_executor', 'p_demand_change');

UPDATE sys_role
SET description = '关联数据源、建任务；管理本人数据源与任务；需求变更；详情添加字段；补全技术映射；监控告警只读；查看与导出采集结果'
WHERE role_id = 'r_executor';
