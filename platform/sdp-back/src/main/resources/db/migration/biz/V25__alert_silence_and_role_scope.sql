-- =====================================================================
-- 迭代二收口（M2 可观测与质量）：
-- 1) 告警静默窗口：计划性维护期内命中规则/任务/级别的通知不再外发，
--    告警记录本身照常落库并在页面可见，窗口结束后不补发，支持人工补发。
-- 2) 脱敏规则按角色生效：role_scope 声明规则适用的角色编码数组，
--    实现字段级差异化可见性（为空时沿用「非明文角色一律脱敏」的既有行为）。
-- =====================================================================

-- ---------- 告警静默窗口 ----------
CREATE TABLE IF NOT EXISTS alert_silence (
  silence_id  VARCHAR(32)  NOT NULL,
  name        VARCHAR(128) NOT NULL,
  rule_id     VARCHAR(32)  DEFAULT NULL COMMENT '空=全部规则',
  job_id      VARCHAR(32)  DEFAULT NULL COMMENT '空=全部任务',
  level       VARCHAR(8)   DEFAULT NULL COMMENT '空=全部级别',
  start_time  DATETIME(3)  NOT NULL,
  end_time    DATETIME(3)  NOT NULL,
  reason      VARCHAR(255) DEFAULT NULL,
  status      VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  owner_id    VARCHAR(32)  DEFAULT NULL,
  create_time DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (silence_id),
  KEY idx_status_window (status, start_time, end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='告警静默窗口';

-- 通知记录状态补充「已静默」
ALTER TABLE alert_notify_log
  MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT '待发送'
  COMMENT '待发送/成功/失败/待人工处理/未配置/已静默';

-- ---------- 脱敏规则按角色生效 ----------
ALTER TABLE desensitize_rule
  ADD COLUMN role_scope JSON DEFAULT NULL
  COMMENT '规则生效的角色编码数组；空=全部非明文角色（管理员/合规管理员默认明文）' AFTER scope;
