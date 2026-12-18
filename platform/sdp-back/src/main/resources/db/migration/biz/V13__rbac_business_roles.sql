-- =====================================================================
-- 权限控制调整：主业务线（需求提交者 / 采集执行者 / 审核者 / 数据治理者 / 管理者）
-- 1) 新增权限点：需求变更、需求字段新增、脱敏规则维护、告警处理
-- 2) 按主业务线角色矩阵重配角色权限（管理者拥有全部权限）
-- 3) 任务表补充创建人 owner_id，用于「仅本人创建的数据可操作」校验
-- =====================================================================

INSERT IGNORE INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_demand_change',     'demand:change',     '需求变更',     'FUNC', 'ALL'),
('p_demand_field_add',  'demand:field_add',  '需求字段新增', 'FUNC', 'ALL'),
('p_compliance_manage', 'compliance:manage', '脱敏规则维护', 'FUNC', 'ALL'),
('p_monitor_manage',    'monitor:manage',    '告警处理',     'FUNC', 'ALL');

UPDATE sys_role SET role_name = '管理者', description = '所有模块可查看、所有操作可执行' WHERE role_id = 'r_admin';
UPDATE sys_role SET role_name = '需求提交者', description = '新增/编辑本人需求；查看与导出采集结果；查看审批中心' WHERE role_id = 'r_submitter';
UPDATE sys_role SET role_name = '采集执行者', description = '关联数据源、建任务；管理本人数据源与任务；详情添加字段；监控告警只读；查看与导出采集结果' WHERE role_id = 'r_executor';
UPDATE sys_role SET role_name = '审核者', description = '查看与审批采集需求/审批中心；只读采集结果；查看审计日志' WHERE role_id = 'r_auditor';
UPDATE sys_role SET role_name = '数据治理者', description = '只读采集需求；查看与导出采集结果；维护脱敏规则；查看审计日志' WHERE role_id = 'r_governor';
UPDATE sys_role SET role_name = '数据治理者（兼容）', description = '与数据治理者权限一致，用于历史合规账号兼容' WHERE role_id = 'r_compliance';

DELETE FROM sys_role_permission WHERE role_id IN ('r_admin', 'r_submitter', 'r_executor', 'r_auditor', 'r_governor', 'r_compliance');

-- 管理者：全部权限
INSERT INTO sys_role_permission (role_id, perm_id)
SELECT 'r_admin', perm_id FROM sys_permission;

-- 需求提交者：采集需求（查看/新增/编辑本人）、采集结果（查看/导出）、审批中心（查看）
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_submitter', 'p_demand_view'),
('r_submitter', 'p_demand_create'),
('r_submitter', 'p_demand_edit'),
('r_submitter', 'p_result_view'),
('r_submitter', 'p_result_export'),
('r_submitter', 'p_approval_view');

-- 采集执行者：采集需求（查看/字段新增/关联数据源/建任务）、数据源管理（查看/管理本人）、
-- 任务调度（查看/配置/执行本人）、采集结果（查看/导出）、监控告警（只读）
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_executor', 'p_demand_view'),
('r_executor', 'p_demand_field_add'),
('r_executor', 'p_source_view'),
('r_executor', 'p_source_manage'),
('r_executor', 'p_job_view'),
('r_executor', 'p_job_config'),
('r_executor', 'p_job_run'),
('r_executor', 'p_result_view'),
('r_executor', 'p_result_export'),
('r_executor', 'p_monitor_view');

-- 审核者：采集需求（查看/审核）、采集结果（只读）、审批中心（查看/审批）、审计日志（查看）
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_auditor', 'p_demand_view'),
('r_auditor', 'p_demand_audit'),
('r_auditor', 'p_result_view'),
('r_auditor', 'p_approval_view'),
('r_auditor', 'p_approval_audit'),
('r_auditor', 'p_audit_view');

-- 数据治理者：采集需求（只读）、采集结果（查看/导出）、脱敏规则（查看/维护）、审计日志（查看）
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_governor', 'p_demand_view'),
('r_governor', 'p_result_view'),
('r_governor', 'p_result_export'),
('r_governor', 'p_compliance_view'),
('r_governor', 'p_compliance_manage'),
('r_governor', 'p_audit_view');

-- 数据合规管理员（兼容数据治理者角色）
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_compliance', 'p_demand_view'),
('r_compliance', 'p_result_view'),
('r_compliance', 'p_result_export'),
('r_compliance', 'p_compliance_view'),
('r_compliance', 'p_compliance_manage'),
('r_compliance', 'p_audit_view');

-- 任务创建人：按关联需求的创建人回填历史任务
ALTER TABLE collect_job ADD COLUMN owner_id VARCHAR(64) NULL COMMENT '创建人' AFTER source_id;
UPDATE collect_job j JOIN collect_demand d ON j.demand_id = d.demand_id
SET j.owner_id = d.owner_id
WHERE j.owner_id IS NULL;
