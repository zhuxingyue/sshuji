-- =====================================================================
-- 迭代二（M2 可观测与质量）：
-- 1) 新增权限点：质量治理、元数据血缘、开放 API、Webhook 管理
-- 2) 告警通知记录表（多渠道送达跟踪）
-- 3) Webhook 订阅与投递记录表
-- 4) 新增 Webhook 失败告警规则
-- =====================================================================

INSERT IGNORE INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_quality_manage',  'quality:manage',  '质量规则与批次治理', 'FUNC', 'ALL'),
('p_lineage_view',    'lineage:view',    '元数据血缘查看',     'FUNC', 'ALL'),
('p_lineage_manage',  'lineage:manage',  '元数据血缘同步',     'FUNC', 'ALL'),
('p_openapi_manage',  'openapi:manage',  '开放 API 管理',      'FUNC', 'ALL'),
('p_webhook_manage',  'webhook:manage',  'Webhook 订阅管理',   'FUNC', 'ALL');

-- 管理者：自动获得全部新增权限
INSERT IGNORE INTO sys_role_permission (role_id, perm_id)
SELECT 'r_admin', perm_id FROM sys_permission
WHERE perm_id IN ('p_quality_manage', 'p_lineage_view', 'p_lineage_manage', 'p_openapi_manage', 'p_webhook_manage');

-- 数据治理者：质量规则/批次治理 + 元数据血缘 + 质量查看
INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_compliance', 'p_quality_view'),
('r_compliance', 'p_quality_manage'),
('r_compliance', 'p_lineage_view'),
('r_compliance', 'p_lineage_manage');

-- 采集执行者：质量查看 + 元数据血缘查看 + Webhook 订阅管理
INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_executor', 'p_quality_view'),
('r_executor', 'p_lineage_view'),
('r_executor', 'p_webhook_manage');

-- 审核者：质量与血缘只读（便于审批时核验）
INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_auditor', 'p_quality_view'),
('r_auditor', 'p_lineage_view');

UPDATE sys_role
SET description = '只读采集需求；查看与导出采集结果；维护脱敏规则；质量规则与批次治理；元数据血缘；查看审计日志'
WHERE role_id = 'r_compliance';

UPDATE sys_role
SET description = '关联数据源、建任务；管理本人数据源与任务；需求变更；详情添加字段；补全技术映射；监控告警查看与认领/关闭；质量与血缘查看；Webhook 订阅；查看与导出采集结果'
WHERE role_id = 'r_executor';

-- ---------- 告警通知记录 ----------
CREATE TABLE IF NOT EXISTS alert_notify_log (
  notify_id       VARCHAR(32)  NOT NULL,
  alert_id        VARCHAR(32)  NOT NULL,
  rule_id         VARCHAR(32)  DEFAULT NULL,
  channel         VARCHAR(16)  NOT NULL COMMENT 'LOG/WEBHOOK/EMAIL/IM',
  target          VARCHAR(255) DEFAULT NULL,
  status          VARCHAR(16)  NOT NULL DEFAULT '待发送' COMMENT '待发送/成功/失败/待人工处理/未配置',
  attempt_count   INT          NOT NULL DEFAULT 0,
  error_msg       VARCHAR(512) DEFAULT NULL,
  next_retry_time DATETIME(3)  DEFAULT NULL,
  sent_time       DATETIME(3)  DEFAULT NULL,
  create_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (notify_id),
  UNIQUE KEY uk_alert_channel (alert_id, channel),
  KEY idx_status_retry (status, next_retry_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='告警通知送达记录';

-- ---------- Webhook 订阅 ----------
CREATE TABLE IF NOT EXISTS webhook_subscription (
  sub_id            VARCHAR(32)  NOT NULL,
  name              VARCHAR(128) NOT NULL,
  url               VARCHAR(512) NOT NULL,
  secret            VARCHAR(256) DEFAULT NULL COMMENT 'HMAC-SHA256 签名密钥（加密存储）',
  events            JSON         DEFAULT NULL COMMENT '订阅事件类型数组，如 ["result.ready"]',
  status            VARCHAR(16)  NOT NULL DEFAULT '启用',
  owner_id          VARCHAR(32)  DEFAULT NULL,
  last_success_time DATETIME(3)  DEFAULT NULL,
  create_time       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (sub_id),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='结果 Webhook 订阅';

-- ---------- Webhook 投递记录 ----------
CREATE TABLE IF NOT EXISTS webhook_delivery (
  delivery_id     VARCHAR(32)  NOT NULL,
  sub_id          VARCHAR(32)  NOT NULL,
  event_type      VARCHAR(64)  NOT NULL,
  payload         TEXT         NOT NULL,
  status          VARCHAR(16)  NOT NULL DEFAULT '待投递' COMMENT '待投递/成功/失败/待人工处理',
  attempt_count   INT          NOT NULL DEFAULT 0,
  max_attempts    INT          NOT NULL DEFAULT 5,
  response_code   INT          DEFAULT NULL,
  last_error      VARCHAR(1024) DEFAULT NULL,
  next_retry_time DATETIME(3)  DEFAULT NULL,
  delivered_time  DATETIME(3)  DEFAULT NULL,
  create_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (delivery_id),
  KEY idx_sub_time (sub_id, create_time),
  KEY idx_status_retry (status, next_retry_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='Webhook 投递记录';

-- ---------- 新增告警规则：Webhook 投递失败 ----------
INSERT IGNORE INTO alert_rule (rule_id, rule_name, metric, threshold, level, notify_channel, repeat_interval, status) VALUES
('ar_webhook_fail', 'Webhook 投递失败', 'webhook_fail', '{"failTimes":5}', 'P2', '["LOG"]', 1800, '启用');

-- ---------- 企业 SSO 提供方配置（可插拔 OIDC/SAML） ----------
CREATE TABLE IF NOT EXISTS sso_provider (
  provider_id   VARCHAR(32)  NOT NULL,
  provider_name VARCHAR(128) NOT NULL,
  provider_type VARCHAR(16)  NOT NULL DEFAULT 'OIDC' COMMENT 'OIDC/SAML',
  issuer        VARCHAR(255) DEFAULT NULL,
  client_id     VARCHAR(128) DEFAULT NULL,
  client_secret VARCHAR(256) DEFAULT NULL COMMENT '加密存储',
  config        JSON         DEFAULT NULL COMMENT 'authorizeUrl/tokenUrl/userInfoUrl/logoutUrl/scope/usernameClaim/roleMap/defaultRole/autoProvision/entryPoint',
  enabled       TINYINT(1)   NOT NULL DEFAULT 0,
  create_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='企业 SSO 提供方';

-- ---------- 开放 API 凭据补充字段（备注名） ----------
ALTER TABLE api_credential
  ADD COLUMN app_name VARCHAR(128) DEFAULT NULL COMMENT '凭据名称' AFTER app_key;
