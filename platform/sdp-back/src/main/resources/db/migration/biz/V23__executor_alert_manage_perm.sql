-- =====================================================================
-- 采集执行者权限调整：监控告警增加「认领 / 关闭」操作权限
-- 1) 为 r_executor 授予 monitor:manage（p_monitor_manage）
-- 2) 同步更新采集执行者角色描述
-- =====================================================================

INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_executor', 'p_monitor_manage');

UPDATE sys_role
SET description = '关联数据源、建任务；管理本人数据源与任务；需求变更；详情添加字段；补全技术映射；监控告警查看与认领/关闭；查看与导出采集结果'
WHERE role_id = 'r_executor';
