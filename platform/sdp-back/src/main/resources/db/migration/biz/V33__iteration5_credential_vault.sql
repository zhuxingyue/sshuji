-- =====================================================================
-- 迭代五 M4.5 批次一（蓝图 credential-vault / source-type-registry / source-config-layers）：
-- 1) 新增 credential：独立出站凭证表（加密存储、掩码回显、可复用/轮换/引用保护）
-- 2) data_source 四层拆分：启用 credential_ref 存 credentialId，新增 default_config 与 config_version
-- 3) 权限：credential:view / credential:manage
-- 4) 兼容双读：旧 conn_config 内联凭据仍可运行，编辑保存或显式绑定凭证后归一
-- =====================================================================

CREATE TABLE IF NOT EXISTS credential (
  credential_id   VARCHAR(32)  NOT NULL COMMENT '凭证ID（cred_*）',
  tenant_id       VARCHAR(32)  NOT NULL DEFAULT 'default' COMMENT '租户ID（预留，默认租户）',
  credential_name VARCHAR(128) NOT NULL COMMENT '凭证名称',
  auth_type       VARCHAR(32)  NOT NULL COMMENT 'NONE/DB_PASSWORD/BASIC/BEARER/API_KEY/AK_SK/SERVICE_TOKEN/CUSTOM_HEADERS/OAUTH2',
  secret_config   MEDIUMTEXT   NOT NULL COMMENT '凭证配置 JSON：非敏感字段明文 + 敏感字段 ENC(...)',
  description     VARCHAR(512) DEFAULT NULL COMMENT '说明',
  owner_id        VARCHAR(32)  DEFAULT NULL COMMENT '创建人ID',
  status          VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  expire_time     DATETIME(3)  DEFAULT NULL COMMENT '过期时间',
  last_check_time DATETIME(3)  DEFAULT NULL COMMENT '最近检查时间',
  last_used_time  DATETIME(3)  DEFAULT NULL COMMENT '最近使用时间',
  create_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted      TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (credential_id),
  KEY idx_owner_status (owner_id, status),
  KEY idx_auth_type (auth_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='数据源出站凭证中心';

ALTER TABLE data_source
  ADD COLUMN default_config JSON DEFAULT NULL COMMENT '默认采集参数（绑定参数默认值，可被需求绑定覆盖）' AFTER conn_config,
  ADD COLUMN config_version INT NOT NULL DEFAULT 1 COMMENT '配置版本（四层结构变更递增）' AFTER default_config,
  ADD KEY idx_credential_ref (credential_ref);

-- 权限点：凭证中心（管理者/采集执行者维护，脚本开发者/审核者/治理者只读）
INSERT IGNORE INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_credential_view',   'credential:view',   '凭证查看', 'FUNC', 'ALL'),
('p_credential_manage', 'credential:manage', '凭证管理', 'FUNC', 'ALL');

INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_admin', 'p_credential_view'),
('r_admin', 'p_credential_manage'),
('r_executor', 'p_credential_view'),
('r_executor', 'p_credential_manage'),
('r_scriptdev', 'p_credential_view'),
('r_auditor', 'p_credential_view'),
('r_governor', 'p_credential_view'),
('r_compliance', 'p_credential_view');
