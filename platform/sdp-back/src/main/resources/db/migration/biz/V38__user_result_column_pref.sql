-- =====================================================================
-- 采集结果列表「显示字段」用户偏好：
-- 按 用户 + 需求 + 结果子表 记录已勾选展示的列，页面刷新或重新登录后恢复，
-- 避免每次进入都要重新勾选。列口径为物理列名（与前端选择器一致）。
-- =====================================================================

CREATE TABLE IF NOT EXISTS user_result_column_pref (
  pref_id      VARCHAR(32)  NOT NULL COMMENT '偏好ID',
  user_id      VARCHAR(32)  NOT NULL COMMENT '用户ID（sys_user.user_id）',
  demand_id    VARCHAR(32)  NOT NULL COMMENT '需求编号',
  table_key    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '结果子表键（空串=默认结果表）',
  columns_json TEXT         NOT NULL COMMENT '已勾选展示的物理列名 JSON 数组',
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (pref_id),
  UNIQUE KEY uk_user_table (user_id, demand_id, table_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='用户采集结果列表字段显示偏好';
