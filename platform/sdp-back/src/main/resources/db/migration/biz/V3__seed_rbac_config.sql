-- =====================================================================
-- RBAC 内置角色 / 权限点 / 角色权限 与基础配置（幂等 seed）
-- 用户账号由 BootstrapRunner 使用 BCrypt 动态初始化，避免明文/固定散列入库
-- =====================================================================

INSERT INTO sys_role (role_id, role_code, role_name, built_in, description) VALUES
('r_admin',      'ROLE_ADMIN',       '系统管理员',     1, '全部权限，含系统配置'),
('r_submitter',  'ROLE_SUBMITTER',   '需求提交者',     1, '登记与维护本人需求'),
('r_auditor',    'ROLE_AUDITOR',     '需求审核人',     1, '需求审批与合规校验'),
('r_executor',   'ROLE_EXECUTOR',    '采集执行者',     1, '任务配置、调度与结果查询'),
('r_governor',   'ROLE_GOVERNOR',    '数据治理员',     1, '质量与元数据治理'),
('r_compliance', 'ROLE_COMPLIANCE',  '数据合规管理员', 1, '授权、脱敏与审计'),
('r_viewer',     'ROLE_VIEWER',      '数据查看者',     1, '授权范围内的结果只读'),
('r_scriptdev',  'ROLE_SCRIPT_DEV',  '脚本开发者',     1, '自动化采集配置（迭代四）');

INSERT INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_dashboard',        'dashboard:view',   '工作台',       'FUNC', 'ALL'),
('p_demand_view',      'demand:view',      '需求查看',     'FUNC', 'ALL'),
('p_demand_create',    'demand:create',    '需求登记',     'FUNC', 'OWNER'),
('p_demand_edit',      'demand:edit',      '需求编辑',     'FUNC', 'OWNER'),
('p_demand_audit',     'demand:audit',     '需求审核',     'FUNC', 'ALL'),
('p_demand_archive',   'demand:archive',   '需求归档',     'FUNC', 'ALL'),
('p_source_view',      'source:view',      '数据源查看',   'FUNC', 'ALL'),
('p_source_manage',    'source:manage',    '数据源管理',   'FUNC', 'ALL'),
('p_job_view',         'job:view',         '任务查看',     'FUNC', 'ALL'),
('p_job_config',       'job:config',       '任务配置',     'FUNC', 'ALL'),
('p_job_run',          'job:run',          '任务触发',     'FUNC', 'ALL'),
('p_result_view',      'result:view',      '结果查看',     'FUNC', 'AUTHORIZED'),
('p_result_export',    'result:export',    '结果导出',     'FUNC', 'AUTHORIZED'),
('p_approval_view',    'approval:view',    '审批查看',     'FUNC', 'ALL'),
('p_approval_audit',   'approval:audit',   '审批处理',     'FUNC', 'ALL'),
('p_quality_view',     'quality:view',     '质量查看',     'FUNC', 'ALL'),
('p_monitor_view',     'monitor:view',     '监控查看',     'FUNC', 'ALL'),
('p_compliance_view',  'compliance:view',  '合规管理',     'FUNC', 'ALL'),
('p_audit_view',       'audit:view',       '审计查看',     'FUNC', 'ALL'),
('p_system_user',      'system:user',      '用户管理',     'FUNC', 'ALL'),
('p_system_role',      'system:role',      '角色权限',     'FUNC', 'ALL');

-- 管理员：全部权限
INSERT INTO sys_role_permission (role_id, perm_id)
SELECT 'r_admin', perm_id FROM sys_permission;

-- 需求提交者
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_submitter','p_dashboard'),('r_submitter','p_demand_view'),('r_submitter','p_demand_create'),
('r_submitter','p_demand_edit'),('r_submitter','p_source_view'),('r_submitter','p_result_view'),
('r_submitter','p_approval_view');

-- 需求审核人
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_auditor','p_dashboard'),('r_auditor','p_demand_view'),('r_auditor','p_demand_audit'),
('r_auditor','p_source_view'),('r_auditor','p_result_view'),('r_auditor','p_approval_view'),
('r_auditor','p_approval_audit'),('r_auditor','p_audit_view');

-- 采集执行者
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_executor','p_dashboard'),('r_executor','p_demand_view'),('r_executor','p_job_view'),
('r_executor','p_job_config'),('r_executor','p_job_run'),('r_executor','p_result_view'),
('r_executor','p_result_export'),('r_executor','p_source_view'),('r_executor','p_monitor_view'),
('r_executor','p_quality_view'),('r_executor','p_approval_view');

-- 数据治理员
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_governor','p_dashboard'),('r_governor','p_demand_view'),('r_governor','p_job_view'),
('r_governor','p_result_view'),('r_governor','p_quality_view'),('r_governor','p_monitor_view'),
('r_governor','p_approval_view');

-- 数据合规管理员
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_compliance','p_dashboard'),('r_compliance','p_demand_view'),('r_compliance','p_compliance_view'),
('r_compliance','p_audit_view'),('r_compliance','p_approval_view'),('r_compliance','p_approval_audit'),
('r_compliance','p_source_view');

-- 数据查看者
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_viewer','p_dashboard'),('r_viewer','p_demand_view'),('r_viewer','p_result_view');

-- 脚本开发者
INSERT INTO sys_role_permission (role_id, perm_id) VALUES
('r_scriptdev','p_dashboard'),('r_scriptdev','p_demand_view'),('r_scriptdev','p_demand_create'),
('r_scriptdev','p_job_view'),('r_scriptdev','p_result_view'),('r_scriptdev','p_source_view');

-- 审批流配置：需求生效 / 脚本准入
INSERT INTO approval_flow (flow_id, biz_type, flow_name, node_config, version, status) VALUES
('flow_demand', 'DEMAND', '需求生效审批', '{"nodes":[{"node":"FIRST","role":"ROLE_AUDITOR","name":"需求审核"}]}', 1, '启用'),
('flow_script', 'SCRIPT', '脚本准入审批', '{"nodes":[{"node":"FIRST","role":"ROLE_AUDITOR","name":"脚本审核"}]}', 1, '启用');

-- 默认脱敏规则（出参兜底，按需调整）
INSERT INTO desensitize_rule (rule_id, field_name, sensitive_type, mask_rule, scope, priority, status) VALUES
('dr_phone',  'phone',    '手机号', 'keep(3,4)',  '{"roles":["ROLE_ADMIN","ROLE_COMPLIANCE"]}', 10, '启用'),
('dr_idcard', 'id_card',  '身份证', 'keep(4,4)',  '{"roles":["ROLE_ADMIN","ROLE_COMPLIANCE"]}', 10, '启用'),
('dr_name',   'name',     '姓名',   'keep(1,0)',  '{"roles":["ROLE_ADMIN","ROLE_COMPLIANCE"]}', 20, '启用'),
('dr_email',  'email',    '邮箱',   'keep(3,8)',  '{"roles":["ROLE_ADMIN","ROLE_COMPLIANCE"]}', 30, '启用');

-- 默认质量规则（MVP：完整性 + 有效性，按 demand 覆盖时新增）
INSERT INTO quality_rule (rule_id, demand_id, field_name, rule_type, rule_expr, action, weight, status) VALUES
('qr_default_completeness', NULL, NULL, '完整性', '{"op":"not_null_required"}', '告警', 0.2500, '启用'),
('qr_default_validity',     NULL, NULL, '有效性', '{"op":"validate_rule"}',    '隔离', 0.2000, '启用');

-- 默认告警规则（MVP 只落规则，通知渠道复用日志/接口）
INSERT INTO alert_rule (rule_id, rule_name, metric, threshold, level, notify_channel, repeat_interval, status) VALUES
('ar_job_fail',   '任务连续失败',   'job_fail_rate',   '{"failTimes":3}',        'P1', '["LOG"]', 600, '启用'),
('ar_source_down','数据源健康异常', 'source_health',   '{"failTimes":2}',        'P2', '["LOG"]', 600, '启用'),
('ar_quality',    '质量评分过低',   'quality_score',   '{"lt":90}',              'P2', '["LOG"]', 900, '启用');
