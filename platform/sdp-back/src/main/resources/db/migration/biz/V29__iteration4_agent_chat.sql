-- =====================================================================
-- 迭代四：AI 助手多轮会话（流式对话）
-- 1) agent_session：按用户隔离的会话列表（左栏）
-- 2) agent_message：会话消息（用户/助手），meta_json 存工具步骤/卡片/确认记录
-- =====================================================================

CREATE TABLE IF NOT EXISTS agent_session (
  session_id    VARCHAR(32)  NOT NULL COMMENT '会话ID',
  user_id       VARCHAR(32)  NOT NULL COMMENT '归属用户ID',
  title         VARCHAR(128) NOT NULL DEFAULT '新对话' COMMENT '会话标题（取首条消息摘要）',
  role_code     VARCHAR(32)  DEFAULT NULL COMMENT '角色技能标识：general/submitter/executor/auditor/governor',
  context_type  VARCHAR(32)  DEFAULT NULL COMMENT '最近上下文类型：demand/source/job/result/...',
  context_id    VARCHAR(64)  DEFAULT NULL COMMENT '最近上下文ID',
  message_count INT          NOT NULL DEFAULT 0 COMMENT '消息条数',
  create_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted    TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (session_id),
  KEY idx_user_time (user_id, update_time),
  KEY idx_user_deleted (user_id, is_deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 助手会话';

CREATE TABLE IF NOT EXISTS agent_message (
  message_id  BIGINT      NOT NULL AUTO_INCREMENT COMMENT '消息ID',
  session_id  VARCHAR(32) NOT NULL COMMENT '会话ID',
  role        VARCHAR(16) NOT NULL COMMENT 'user / assistant',
  content     MEDIUMTEXT  DEFAULT NULL COMMENT '文本内容',
  meta_json   MEDIUMTEXT  DEFAULT NULL COMMENT '结构化元数据：tools/cards/confirms',
  trace_id    VARCHAR(64) DEFAULT NULL COMMENT 'Agent 链路追踪ID',
  model       VARCHAR(64) DEFAULT NULL COMMENT '模型标识',
  tokens      INT         NOT NULL DEFAULT 0 COMMENT '消耗 Token',
  status      VARCHAR(16) NOT NULL DEFAULT 'done' COMMENT 'done/failed/streaming',
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (message_id),
  KEY idx_session_msg (session_id, message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 助手会话消息';
