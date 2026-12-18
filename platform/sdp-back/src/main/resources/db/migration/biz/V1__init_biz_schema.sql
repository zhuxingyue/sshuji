-- =====================================================================
-- 数据采集平台 V1.2 业务库 sdp_biz 初始化
-- 目标数据库：MySQL 5.7.33（RANGE COLUMNS 分区可用；不使用 8.0 专有语法）
-- 口径：demand_id 为唯一业务主轴；不建跨表物理外键；统一审计字段 + 软删除
-- =====================================================================

-- ---------- 1. 采集需求主表（FR-01，全平台主轴） ----------
CREATE TABLE IF NOT EXISTS collect_demand (
  demand_id    VARCHAR(32)   NOT NULL COMMENT '需求编号，全平台关联主键',
  demand_name  VARCHAR(128)  NOT NULL COMMENT '需求名称',
  source_id    VARCHAR(32)   NOT NULL COMMENT '关联数据源',
  source_type  VARCHAR(16)   NOT NULL COMMENT 'DB/API/FILE/WEB',
  source_config JSON         NULL COMMENT '连接与采集参数，敏感项加密或引用',
  field_list   JSON          NULL COMMENT '字段清单及业务口径',
  priority     TINYINT       NOT NULL DEFAULT 3 COMMENT '优先级1-5',
  owner_id     VARCHAR(32)   NOT NULL COMMENT '需求负责人',
  status       VARCHAR(16)   NOT NULL DEFAULT '待审核' COMMENT '新建/待审核/已生效/采集中/已完成/已驳回/已归档',
  auth_basis   VARCHAR(64)   DEFAULT NULL COMMENT '授权依据，合规硬门禁',
  remark       VARCHAR(512)  DEFAULT NULL COMMENT '需求说明',
  version      INT           NOT NULL DEFAULT 1 COMMENT '当前版本',
  create_time  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted   TINYINT(1)    NOT NULL DEFAULT 0,
  PRIMARY KEY (demand_id),
  KEY idx_source (source_id),
  KEY idx_owner_status (owner_id, status),
  KEY idx_status_time (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='采集需求主表';

-- ---------- 2. 需求历史版本（新增） ----------
CREATE TABLE IF NOT EXISTS collect_demand_history (
  history_id   BIGINT        NOT NULL AUTO_INCREMENT,
  demand_id    VARCHAR(32)   NOT NULL,
  version      INT           NOT NULL,
  snapshot     JSON          NOT NULL COMMENT '需求快照',
  operator_id  VARCHAR(32)   DEFAULT NULL,
  create_time  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (history_id),
  KEY idx_demand_ver (demand_id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='需求历史版本表';

-- ---------- 3. 字段映射规则（FR-02） ----------
CREATE TABLE IF NOT EXISTS field_mapping (
  mapping_id     VARCHAR(32)  NOT NULL,
  demand_id      VARCHAR(32)  NOT NULL,
  version        INT          NOT NULL DEFAULT 1,
  result_field   VARCHAR(64)  NOT NULL COMMENT '目标字段',
  source_field   VARCHAR(128) NOT NULL COMMENT '源字段或路径表达式',
  data_type      VARCHAR(16)  NOT NULL COMMENT '字符串/整型/浮点/日期/布尔',
  transform_rule VARCHAR(255) DEFAULT NULL COMMENT 'trim/lower/upper/date:yyyy-MM-dd 等',
  validate_rule  VARCHAR(255) DEFAULT NULL COMMENT 'notNull/regex:../enum:a|b/maxLen:n',
  default_value  VARCHAR(255) DEFAULT NULL,
  is_required    TINYINT(1)   NOT NULL DEFAULT 0,
  biz_meaning    VARCHAR(255) DEFAULT NULL,
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (mapping_id),
  UNIQUE KEY uk_demand_ver_field (demand_id, version, result_field),
  KEY idx_demand (demand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='字段映射规则表';

-- ---------- 4. 定时任务配置（FR-03） ----------
CREATE TABLE IF NOT EXISTS collect_job (
  job_id           VARCHAR(32)  NOT NULL,
  demand_id        VARCHAR(32)  NOT NULL,
  source_id        VARCHAR(32)  NOT NULL,
  job_name         VARCHAR(128) NOT NULL,
  cron_expr        VARCHAR(64)  NOT NULL,
  depends_on       JSON         DEFAULT NULL COMMENT '前置任务ID数组，DAG',
  concurrency      INT          NOT NULL DEFAULT 1,
  job_status       VARCHAR(16)  NOT NULL DEFAULT '启用',
  retry_times      TINYINT      NOT NULL DEFAULT 3,
  retry_interval   INT          NOT NULL DEFAULT 60,
  timeout          INT          NOT NULL DEFAULT 300,
  notify_url       VARCHAR(255) DEFAULT NULL,
  exec_type_default VARCHAR(16) NOT NULL DEFAULT 'manual' COMMENT 'manual/ai_generated/custom_script/api_config',
  last_exec_status VARCHAR(16)  DEFAULT NULL,
  last_exec_time   DATETIME(3)  DEFAULT NULL,
  create_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted       TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (job_id),
  KEY idx_demand (demand_id),
  KEY idx_source_status (source_id, job_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='定时任务配置表';

-- ---------- 5. 数据源（FR-07） ----------
CREATE TABLE IF NOT EXISTS data_source (
  source_id      VARCHAR(32)  NOT NULL,
  source_name    VARCHAR(128) NOT NULL,
  source_type    VARCHAR(16)  NOT NULL COMMENT 'DB/API/FILE/WEB',
  conn_config    JSON         NULL COMMENT '连接配置（密码加密存储）',
  credential_ref VARCHAR(64)  DEFAULT NULL COMMENT '凭据引用',
  auth_basis     VARCHAR(64)  NOT NULL COMMENT '授权方式：自有系统/官方API/公开数据/授权协议',
  rate_limit     INT          NOT NULL DEFAULT 5 COMMENT '每秒最大请求数',
  min_interval   INT          NOT NULL DEFAULT 3 COMMENT '最小访问间隔(秒)',
  health_status  VARCHAR(16)  NOT NULL DEFAULT '未知' COMMENT '正常/异常/未知',
  last_probe_time DATETIME(3) DEFAULT NULL,
  owner_id       VARCHAR(32)  DEFAULT NULL,
  status         VARCHAR(16)  NOT NULL DEFAULT '启用',
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted     TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (source_id),
  KEY idx_type_status (source_type, status),
  KEY idx_owner (owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='数据源注册表';

-- ---------- 6. 数据源健康探测历史（新增） ----------
CREATE TABLE IF NOT EXISTS source_health_probe (
  probe_id    BIGINT       NOT NULL AUTO_INCREMENT,
  source_id   VARCHAR(32)  NOT NULL,
  probe_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  status      VARCHAR(16)  NOT NULL,
  latency_ms  INT          DEFAULT NULL,
  message     VARCHAR(512) DEFAULT NULL,
  PRIMARY KEY (probe_id),
  KEY idx_source_time (source_id, probe_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='数据源健康探测历史';

-- ---------- 7. 权限：用户 / 角色 / 关联 / 权限点 / 角色权限（FR-04） ----------
CREATE TABLE IF NOT EXISTS sys_user (
  user_id        VARCHAR(32)  NOT NULL,
  username       VARCHAR(64)  NOT NULL,
  password_hash  VARCHAR(100) DEFAULT NULL,
  real_name      VARCHAR(64)  NOT NULL,
  dept           VARCHAR(64)  DEFAULT NULL,
  email          VARCHAR(128) DEFAULT NULL,
  status         VARCHAR(16)  NOT NULL DEFAULT '启用',
  sso_subject    VARCHAR(128) DEFAULT NULL,
  last_login_time DATETIME(3) DEFAULT NULL,
  pwd_fail_count INT          NOT NULL DEFAULT 0,
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted     TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id),
  UNIQUE KEY uk_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='系统用户';

CREATE TABLE IF NOT EXISTS sys_role (
  role_id     VARCHAR(32)  NOT NULL,
  role_code   VARCHAR(64)  NOT NULL,
  role_name   VARCHAR(64)  NOT NULL,
  built_in    TINYINT(1)   NOT NULL DEFAULT 0,
  description VARCHAR(255) DEFAULT NULL,
  create_time DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (role_id),
  UNIQUE KEY uk_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='角色（内置8角色）';

CREATE TABLE IF NOT EXISTS sys_user_role (
  user_id    VARCHAR(32) NOT NULL,
  role_id    VARCHAR(32) NOT NULL,
  grant_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='用户角色关联';

CREATE TABLE IF NOT EXISTS sys_permission (
  perm_id    VARCHAR(32)  NOT NULL,
  perm_code  VARCHAR(64)  NOT NULL COMMENT '资源:动作，如 demand:create',
  perm_name  VARCHAR(64)  NOT NULL,
  perm_type  VARCHAR(16)  NOT NULL DEFAULT 'FUNC' COMMENT 'FUNC/DATA',
  parent_id  VARCHAR(32)  DEFAULT NULL,
  data_scope VARCHAR(32)  DEFAULT NULL COMMENT 'ALL/OWNER/DEPT/AUTHORIZED',
  PRIMARY KEY (perm_id),
  UNIQUE KEY uk_perm_code (perm_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='权限点';

CREATE TABLE IF NOT EXISTS sys_role_permission (
  role_id    VARCHAR(32) NOT NULL,
  perm_id    VARCHAR(32) NOT NULL,
  PRIMARY KEY (role_id, perm_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='角色权限关联';

-- ---------- 8. 开放 API 凭据（FR-06） ----------
CREATE TABLE IF NOT EXISTS api_credential (
  app_key      VARCHAR(64)  NOT NULL,
  app_secret   VARCHAR(256) NOT NULL COMMENT '加密存储',
  owner_id     VARCHAR(32)  DEFAULT NULL,
  limit_qps    INT          NOT NULL DEFAULT 10,
  quota        BIGINT       NOT NULL DEFAULT 0,
  quota_used   BIGINT       NOT NULL DEFAULT 0,
  status       VARCHAR(16)  NOT NULL DEFAULT '启用',
  expire_time  DATETIME(3)  DEFAULT NULL,
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (app_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='开放API凭据';

-- ---------- 9. 脱敏规则（FR-08） ----------
CREATE TABLE IF NOT EXISTS desensitize_rule (
  rule_id        VARCHAR(32)  NOT NULL,
  field_name     VARCHAR(64)  NOT NULL,
  sensitive_type VARCHAR(32)  NOT NULL COMMENT '身份证/手机号/姓名/地址/银行卡',
  mask_rule      VARCHAR(128) NOT NULL COMMENT 'keep(3,4)/hash(SHA256)/full',
  scope          JSON         DEFAULT NULL COMMENT '{"roles":[...],"level":">=敏感"}',
  priority       INT          NOT NULL DEFAULT 100,
  status         VARCHAR(16)  NOT NULL DEFAULT '启用',
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (rule_id),
  KEY idx_field (field_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='脱敏规则';

-- ---------- 10. 审计日志（合规，6 个月在线） ----------
CREATE TABLE IF NOT EXISTS audit_log (
  log_id   BIGINT       NOT NULL AUTO_INCREMENT,
  user_id  VARCHAR(32)  DEFAULT NULL,
  username VARCHAR(64)  DEFAULT NULL,
  module   VARCHAR(32)  NOT NULL,
  action   VARCHAR(32)  NOT NULL,
  biz_id   VARCHAR(64)  DEFAULT NULL,
  detail   TEXT         DEFAULT NULL,
  ip       VARCHAR(64)  DEFAULT NULL,
  op_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  trace_id VARCHAR(64)  DEFAULT NULL,
  PRIMARY KEY (log_id, op_time),
  KEY idx_biz (biz_id, op_time),
  KEY idx_user_time (user_id, op_time),
  KEY idx_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='操作审计日志'
PARTITION BY RANGE COLUMNS(op_time) (
  PARTITION p202601 VALUES LESS THAN ('2026-02-01'),
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION p202603 VALUES LESS THAN ('2026-04-01'),
  PARTITION p202604 VALUES LESS THAN ('2026-05-01'),
  PARTITION p202605 VALUES LESS THAN ('2026-06-01'),
  PARTITION p202606 VALUES LESS THAN ('2026-07-01'),
  PARTITION p202607 VALUES LESS THAN ('2026-08-01'),
  PARTITION p202608 VALUES LESS THAN ('2026-09-01'),
  PARTITION p202609 VALUES LESS THAN ('2026-10-01'),
  PARTITION p202610 VALUES LESS THAN ('2026-11-01'),
  PARTITION p202611 VALUES LESS THAN ('2026-12-01'),
  PARTITION p202612 VALUES LESS THAN ('2027-01-01'),
  PARTITION pmax    VALUES LESS THAN (MAXVALUE)
);

-- ---------- 11. 质量治理（FR-09） ----------
CREATE TABLE IF NOT EXISTS quality_rule (
  rule_id    VARCHAR(32)  NOT NULL,
  demand_id  VARCHAR(32)  DEFAULT NULL,
  field_name VARCHAR(64)  DEFAULT NULL,
  rule_type  VARCHAR(32)  NOT NULL COMMENT '完整性/唯一性/有效性/一致性/及时性/波动性',
  rule_expr  JSON         DEFAULT NULL,
  action     VARCHAR(16)  NOT NULL DEFAULT '告警' COMMENT '告警/隔离/阻断',
  weight     DECIMAL(6,4) NOT NULL DEFAULT 0.1000,
  status     VARCHAR(16)  NOT NULL DEFAULT '启用',
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (rule_id),
  KEY idx_demand_type (demand_id, rule_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='质量规则';

CREATE TABLE IF NOT EXISTS metadata_asset (
  asset_id       VARCHAR(32)  NOT NULL,
  asset_type     VARCHAR(16)  NOT NULL COMMENT '表/字段/结果集',
  asset_name     VARCHAR(128) NOT NULL,
  biz_desc       VARCHAR(255) DEFAULT NULL,
  owner_id       VARCHAR(32)  DEFAULT NULL,
  security_level VARCHAR(16)  NOT NULL DEFAULT '内部' COMMENT '公开/内部/敏感/机密',
  technical_meta JSON         DEFAULT NULL,
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (asset_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='元数据资产';

CREATE TABLE IF NOT EXISTS data_lineage (
  lineage_id   VARCHAR(32)  NOT NULL,
  line_type    VARCHAR(16)  NOT NULL DEFAULT 'FIELD',
  src_asset    VARCHAR(128) DEFAULT NULL,
  src_field    VARCHAR(128) DEFAULT NULL,
  dst_asset    VARCHAR(128) DEFAULT NULL,
  dst_field    VARCHAR(128) DEFAULT NULL,
  field_name   VARCHAR(128) DEFAULT NULL COMMENT '兼容旧口径',
  demand_id    VARCHAR(32)  DEFAULT NULL,
  job_id       VARCHAR(32)  DEFAULT NULL,
  batch_no     VARCHAR(32)  DEFAULT NULL,
  transform_ref VARCHAR(64) DEFAULT NULL COMMENT 'field_mapping.mapping_id',
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (lineage_id),
  KEY idx_src (src_asset, src_field),
  KEY idx_dst (dst_asset, dst_field),
  KEY idx_demand (demand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='字段级数据血缘';

-- ---------- 12. 监控告警（FR-10） ----------
CREATE TABLE IF NOT EXISTS alert_rule (
  rule_id         VARCHAR(32)  NOT NULL,
  rule_name       VARCHAR(128) NOT NULL,
  metric          VARCHAR(64)  NOT NULL,
  threshold       JSON         DEFAULT NULL,
  level           VARCHAR(8)   NOT NULL DEFAULT 'P2',
  notify_channel  JSON         DEFAULT NULL,
  repeat_interval INT          NOT NULL DEFAULT 600,
  status          VARCHAR(16)  NOT NULL DEFAULT '启用',
  create_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (rule_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='告警规则';

CREATE TABLE IF NOT EXISTS alert_record (
  record_id    VARCHAR(32)  NOT NULL,
  rule_id      VARCHAR(32)  NOT NULL,
  demand_id    VARCHAR(32)  DEFAULT NULL,
  job_id       VARCHAR(32)  DEFAULT NULL,
  alert_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  level        VARCHAR(8)   NOT NULL,
  content      VARCHAR(1024) NOT NULL,
  handle_status VARCHAR(16) NOT NULL DEFAULT '待处理',
  claimer_id   VARCHAR(32)  DEFAULT NULL,
  claim_time   DATETIME(3)  DEFAULT NULL,
  close_time   DATETIME(3)  DEFAULT NULL,
  PRIMARY KEY (record_id),
  KEY idx_rule_time (rule_id, alert_time),
  KEY idx_status (handle_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='告警记录';

-- ---------- 13. 审批流（FR-11） ----------
CREATE TABLE IF NOT EXISTS approval_flow (
  flow_id     VARCHAR(32)  NOT NULL,
  biz_type    VARCHAR(32)  NOT NULL COMMENT '需求生效/脚本准入/数据导出/接口配置',
  flow_name   VARCHAR(128) NOT NULL,
  node_config JSON         DEFAULT NULL,
  version     INT          NOT NULL DEFAULT 1,
  status      VARCHAR(16)  NOT NULL DEFAULT '启用',
  create_time DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (flow_id),
  UNIQUE KEY uk_biz_type (biz_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='审批流配置';

CREATE TABLE IF NOT EXISTS approval_record (
  record_id         VARCHAR(32)  NOT NULL,
  flow_id           VARCHAR(32)  NOT NULL,
  biz_type          VARCHAR(32)  NOT NULL,
  biz_id            VARCHAR(64)  NOT NULL,
  node              VARCHAR(32)  NOT NULL DEFAULT 'FIRST',
  approver_id       VARCHAR(32)  NOT NULL,
  approver_name     VARCHAR(64)  DEFAULT NULL,
  action            VARCHAR(16)  NOT NULL COMMENT '通过/驳回',
  opinion           VARCHAR(512) DEFAULT NULL,
  high_risk_confirm TINYINT(1)   NOT NULL DEFAULT 0,
  op_time           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (record_id),
  KEY idx_flow_biz (flow_id, biz_id),
  KEY idx_biz (biz_type, biz_id),
  KEY idx_approver_time (approver_id, op_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='审批记录';

-- ---------- 14. 自动化采集（FR-12，MVP 仅建模） ----------
CREATE TABLE IF NOT EXISTS custom_script (
  script_id          VARCHAR(32)  NOT NULL,
  demand_id          VARCHAR(32)  DEFAULT NULL,
  name               VARCHAR(128) NOT NULL,
  language           VARCHAR(16)  NOT NULL COMMENT 'python/javascript',
  content            MEDIUMTEXT   NOT NULL,
  content_hash       CHAR(64)     NOT NULL,
  version            INT          NOT NULL DEFAULT 1,
  owner_id           VARCHAR(32)  DEFAULT NULL,
  dependency_manifest TEXT        DEFAULT NULL,
  params             JSON         DEFAULT NULL,
  status             VARCHAR(16)  NOT NULL DEFAULT '草稿' COMMENT '草稿/调试中/待审批/已生效/停用',
  create_time        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (script_id),
  KEY idx_demand (demand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='自定义脚本';

CREATE TABLE IF NOT EXISTS api_collect_config (
  config_id           VARCHAR(32) NOT NULL,
  demand_id           VARCHAR(32) DEFAULT NULL,
  source_id           VARCHAR(32) DEFAULT NULL,
  name                VARCHAR(128) NOT NULL,
  config_json         JSON        NOT NULL COMMENT '双视图唯一数据源',
  form_schema_version VARCHAR(16) NOT NULL DEFAULT 'v1',
  version             INT         NOT NULL DEFAULT 1,
  status              VARCHAR(16) NOT NULL DEFAULT '草稿',
  create_time         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (config_id),
  KEY idx_demand (demand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='接口采集配置';

-- ---------- 15. 结果去重登记（新增，跨库强一致兜底） ----------
CREATE TABLE IF NOT EXISTS result_dedup (
  demand_id   VARCHAR(32) NOT NULL,
  data_md5    CHAR(32)    NOT NULL,
  result_id   BIGINT      DEFAULT NULL,
  job_id      VARCHAR(32) DEFAULT NULL,
  batch_no    VARCHAR(32) DEFAULT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (demand_id, data_md5),
  KEY idx_result (result_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='结果去重登记表';

-- ---------- 16. 增量水位线（新增） ----------
CREATE TABLE IF NOT EXISTS watermark_store (
  job_id       VARCHAR(32)  NOT NULL,
  demand_id    VARCHAR(32)  NOT NULL,
  watermark    VARCHAR(255) NOT NULL,
  watermark_type VARCHAR(16) NOT NULL DEFAULT 'STRING',
  batch_no     VARCHAR(32)  DEFAULT NULL,
  update_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='任务增量水位线';

-- ---------- 17. 导出记录（新增） ----------
CREATE TABLE IF NOT EXISTS export_record (
  export_id    VARCHAR(32)  NOT NULL,
  demand_id    VARCHAR(32)  NOT NULL,
  user_id      VARCHAR(32)  NOT NULL,
  row_count    INT          NOT NULL DEFAULT 0,
  file_key     VARCHAR(255) DEFAULT NULL,
  status       VARCHAR(16)  NOT NULL DEFAULT '生成中',
  expire_time  DATETIME(3)  DEFAULT NULL,
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (export_id),
  KEY idx_demand (demand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='结果导出记录';

-- ---------- 18. 事务消息 outbox（新增，MQ 发送失败补发） ----------
CREATE TABLE IF NOT EXISTS outbox_event (
  event_id     VARCHAR(32)  NOT NULL,
  event_type   VARCHAR(64)  NOT NULL,
  payload      JSON         NOT NULL,
  status       VARCHAR(16)  NOT NULL DEFAULT '待发送',
  retry_count  INT          NOT NULL DEFAULT 0,
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (event_id),
  KEY idx_status_time (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='事务消息发件箱';
