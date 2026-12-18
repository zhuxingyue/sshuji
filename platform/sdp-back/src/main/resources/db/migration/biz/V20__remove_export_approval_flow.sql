-- =====================================================================
-- 撤掉数据导出审批：审批流程仅保留需求生效 / 脚本准入
-- 1) 清理 EXPORT 审批流与历史导出审批记录
-- 2) 恢复数据治理/合规角色权限（移除审批中心查看与审批权限）
-- 3) export_record 导出审批相关字段已在库中单独回退
-- =====================================================================

DELETE FROM approval_record WHERE biz_type = 'EXPORT';
DELETE FROM approval_flow WHERE biz_type = 'EXPORT';
DELETE FROM sys_role_permission
WHERE role_id = 'r_compliance' AND perm_id IN ('p_approval_view', 'p_approval_audit');
