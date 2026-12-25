-- =====================================================================
-- 迭代四 M4.1（蓝图 ai-script-studio / script-editor / script-test-harness / ai-script-sandbox / sandbox-task-protocol）：
-- 1) custom_script 扩展：说明/来源/网络白名单/超时、最近静态检查快照、生效版本快照
-- 2) script_check_report：静态安全准入检查报告（工作台检查留痕与提交审批门禁）
-- 3) script_test_run：样例测试/试运行记录（对接 sandbox-service 任务）
-- 4) sandbox_task：平台侧沙箱任务台账（task_id 幂等、状态/错误码/行数/耗时/产物摘要）
-- 5) script_version：脚本版本快照（保存/提交/生效/回滚溯源）
-- 6) 权限：script:view / script:manage（r_admin、r_scriptdev、r_executor 可管理；r_auditor、r_compliance 只读）
-- =====================================================================

ALTER TABLE custom_script
  ADD COLUMN description VARCHAR(512) DEFAULT NULL COMMENT '脚本说明' AFTER name,
  ADD COLUMN source_type VARCHAR(32) NOT NULL DEFAULT 'manual' COMMENT '来源：manual 手工编写/ai_generated AI 生成/imported 导入' AFTER description,
  ADD COLUMN network_whitelist TEXT DEFAULT NULL COMMENT '外网域名白名单（JSON 数组，留空表示不允许外网访问）' AFTER dependency_manifest,
  ADD COLUMN timeout_ms INT NOT NULL DEFAULT 30000 COMMENT '单次执行超时（毫秒）' AFTER network_whitelist,
  ADD COLUMN last_check_status VARCHAR(16) DEFAULT NULL COMMENT '最近静态检查结果：PASS/WARN/FAIL' AFTER params,
  ADD COLUMN last_check_hash CHAR(64) DEFAULT NULL COMMENT '最近检查对应的脚本内容 SHA-256' AFTER last_check_status,
  ADD COLUMN last_check_time DATETIME(3) DEFAULT NULL COMMENT '最近检查时间' AFTER last_check_hash,
  ADD COLUMN last_check_summary VARCHAR(512) DEFAULT NULL COMMENT '最近检查摘要' AFTER last_check_time,
  ADD COLUMN approved_version INT DEFAULT NULL COMMENT '已生效版本号' AFTER status,
  ADD COLUMN approved_hash CHAR(64) DEFAULT NULL COMMENT '已生效版本内容 SHA-256' AFTER approved_version,
  ADD COLUMN approved_time DATETIME(3) DEFAULT NULL COMMENT '生效时间' AFTER approved_hash,
  ADD KEY idx_status_time (status, update_time),
  ADD KEY idx_owner (owner_id);

CREATE TABLE IF NOT EXISTS script_check_report (
  report_id      VARCHAR(32)  NOT NULL COMMENT '检查报告ID',
  script_id      VARCHAR(32)  NOT NULL COMMENT '脚本ID',
  content_hash   CHAR(64)     NOT NULL COMMENT '被检查内容 SHA-256',
  status         VARCHAR(16)  NOT NULL COMMENT 'PASS/WARN/FAIL',
  error_count    INT          NOT NULL DEFAULT 0 COMMENT 'error 级问题数',
  warning_count  INT          NOT NULL DEFAULT 0 COMMENT 'warning 级问题数',
  findings_json  MEDIUMTEXT   NOT NULL COMMENT '问题明细（含行列定位）',
  source         VARCHAR(16)  NOT NULL DEFAULT 'workbench' COMMENT '触发来源：workbench/approval/agent',
  operator_id    VARCHAR(32)  DEFAULT NULL COMMENT '操作人ID',
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (report_id),
  KEY idx_script_time (script_id, create_time),
  KEY idx_script_hash (script_id, content_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='脚本静态安全准入检查报告';

CREATE TABLE IF NOT EXISTS script_test_run (
  run_id           VARCHAR(32)  NOT NULL COMMENT '试运行记录ID',
  script_id        VARCHAR(32)  NOT NULL COMMENT '脚本ID',
  content_hash     CHAR(64)     NOT NULL COMMENT '被执行的脚本内容 SHA-256',
  runtime          VARCHAR(16)  NOT NULL COMMENT 'python/node',
  mode             VARCHAR(16)  NOT NULL DEFAULT 'dry_run' COMMENT 'dry_run/execute',
  params_json      TEXT         DEFAULT NULL COMMENT '任务参数（JSON 对象）',
  input_rows_json  MEDIUMTEXT   DEFAULT NULL COMMENT '样例输入行（JSON 数组）',
  input_row_count  INT          NOT NULL DEFAULT 0 COMMENT '样例输入行数',
  task_id          VARCHAR(64)  DEFAULT NULL COMMENT '沙箱任务ID（sbx_*）',
  status           VARCHAR(16)  NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED/RUNNING/SUCCEEDED/FAILED/TIMEOUT/CANCELLED',
  error_code       VARCHAR(32)  DEFAULT NULL COMMENT '错误码',
  error_message    VARCHAR(1024) DEFAULT NULL COMMENT '错误信息',
  row_count        INT          DEFAULT NULL COMMENT '结果行数',
  duration_ms      INT          DEFAULT NULL COMMENT '执行耗时（毫秒）',
  schema_json      TEXT         DEFAULT NULL COMMENT '结果字段结构',
  preview_json     MEDIUMTEXT   DEFAULT NULL COMMENT '预览行（最多 20 行）',
  warnings_json    TEXT         DEFAULT NULL COMMENT '告警信息',
  artifact_json    TEXT         DEFAULT NULL COMMENT '产物引用（sha256/bytes/expiresAt）',
  operator_id      VARCHAR(32)  DEFAULT NULL COMMENT '操作人ID',
  create_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (run_id),
  KEY idx_script_time (script_id, create_time),
  KEY idx_task (task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='脚本试运行记录';

CREATE TABLE IF NOT EXISTS sandbox_task (
  task_id            VARCHAR(64)  NOT NULL COMMENT '沙箱任务ID（sbx_*）',
  biz_type           VARCHAR(32)  NOT NULL DEFAULT 'SCRIPT_TEST' COMMENT '业务类型：SCRIPT_TEST 试运行/SCRIPT_EXEC 任务执行',
  biz_id             VARCHAR(64)  DEFAULT NULL COMMENT '业务ID（run_id 或执行批次号）',
  trace_id           VARCHAR(64)  DEFAULT NULL COMMENT '链路追踪ID',
  script_id          VARCHAR(32)  DEFAULT NULL COMMENT '脚本ID',
  runtime            VARCHAR(16)  NOT NULL COMMENT 'python/node',
  mode               VARCHAR(16)  NOT NULL COMMENT 'dry_run/execute',
  status             VARCHAR(16)  NOT NULL COMMENT 'QUEUED/RUNNING/SUCCEEDED/FAILED/TIMEOUT/CANCELLED',
  error_code         VARCHAR(32)  DEFAULT NULL COMMENT '错误码',
  error_message      VARCHAR(1024) DEFAULT NULL COMMENT '错误信息',
  row_count          INT          DEFAULT NULL COMMENT '结果行数',
  duration_ms        INT          DEFAULT NULL COMMENT '执行耗时（毫秒）',
  artifact_sha256    CHAR(64)     DEFAULT NULL COMMENT '产物 SHA-256',
  artifact_bytes     BIGINT       DEFAULT NULL COMMENT '产物字节数',
  artifact_expires_at DATETIME(3) DEFAULT NULL COMMENT '产物过期时间',
  create_time        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (task_id),
  KEY idx_biz (biz_type, biz_id),
  KEY idx_status_time (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='沙箱任务台账';

CREATE TABLE IF NOT EXISTS script_version (
  version_id          VARCHAR(32)  NOT NULL COMMENT '版本快照ID',
  script_id           VARCHAR(32)  NOT NULL COMMENT '脚本ID',
  version             INT          NOT NULL COMMENT '版本号',
  name                VARCHAR(128) NOT NULL COMMENT '脚本名称快照',
  language            VARCHAR(16)  NOT NULL COMMENT 'python/javascript',
  content             MEDIUMTEXT   NOT NULL COMMENT '脚本内容快照',
  content_hash        CHAR(64)     NOT NULL COMMENT '内容 SHA-256',
  dependency_manifest TEXT         DEFAULT NULL COMMENT '依赖清单',
  network_whitelist   TEXT         DEFAULT NULL COMMENT '网络白名单',
  params              JSON         DEFAULT NULL COMMENT '默认参数',
  timeout_ms          INT          NOT NULL DEFAULT 30000 COMMENT '超时（毫秒）',
  change_note         VARCHAR(512) DEFAULT NULL COMMENT '变更说明',
  source              VARCHAR(16)  NOT NULL DEFAULT 'save' COMMENT 'save/submit/approve/rollback/agent',
  operator_id         VARCHAR(32)  DEFAULT NULL COMMENT '操作人ID',
  create_time         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (version_id),
  UNIQUE KEY uk_script_version (script_id, version),
  KEY idx_script_time (script_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='脚本版本快照';

-- 权限点：脚本工作台
INSERT IGNORE INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_script_view',   'script:view',   '脚本查看', 'FUNC', 'ALL'),
('p_script_manage', 'script:manage', '脚本管理', 'FUNC', 'ALL');

INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_admin', 'p_script_view'),
('r_admin', 'p_script_manage'),
('r_scriptdev', 'p_script_view'),
('r_scriptdev', 'p_script_manage'),
('r_executor', 'p_script_view'),
('r_executor', 'p_script_manage'),
('r_auditor', 'p_script_view'),
('r_compliance', 'p_script_view');

UPDATE sys_role
SET description = '脚本工作台编写/静态检查/试运行/提交审批；查看需求、任务与采集结果'
WHERE role_id = 'r_scriptdev';
