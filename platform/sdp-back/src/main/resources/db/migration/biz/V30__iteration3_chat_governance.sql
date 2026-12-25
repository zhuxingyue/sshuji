-- =====================================================================
-- 迭代三 P2 收尾（蓝图 ai-chat-governance）：对话会话治理
-- 1) pinned：会话置顶，列表按 pinned DESC, update_time DESC 排序
-- 2) summary / summary_upto_id：长会话较早轮次摘要（控制上下文成本，原始消息仍保留）
-- 保留期清理复用既有 is_deleted / update_time，无需新增列
-- =====================================================================

ALTER TABLE agent_session
  ADD COLUMN pinned TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否置顶：1 置顶 / 0 普通' AFTER message_count,
  ADD COLUMN summary TEXT DEFAULT NULL COMMENT '长会话摘要（较早轮次压缩内容）' AFTER pinned,
  ADD COLUMN summary_upto_id BIGINT DEFAULT NULL COMMENT '摘要已覆盖到的最后消息ID' AFTER summary,
  ADD KEY idx_user_pin_time (user_id, is_deleted, pinned, update_time);
