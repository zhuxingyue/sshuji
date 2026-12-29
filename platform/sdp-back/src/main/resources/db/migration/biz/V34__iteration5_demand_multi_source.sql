-- =====================================================================
-- 迭代五 M4.5 批次二（FR-01/07）：需求多源绑定与参数变量
--   - 新增 demand_source：一个需求 1:N 绑定多个数据源，每条绑定含 source_key、采集参数/变量
--   - collect_job 增 demand_source_id / source_key（source_id 冗余保留）
--   - 存量 collect_demand.source_id/source_config 回填为 source_key='default' 默认绑定
-- 说明：MySQL 5.7 兼容；expand 只增不减；后续解绑物理删除绑定（避免未删除列与唯一键冲突）
-- =====================================================================

CREATE TABLE IF NOT EXISTS demand_source (
  demand_source_id VARCHAR(32)  NOT NULL COMMENT '绑定ID',
  tenant_id        VARCHAR(32)  NOT NULL DEFAULT 'default' COMMENT '租户ID（预留）',
  demand_id        VARCHAR(32)  NOT NULL COMMENT '需求ID',
  source_id        VARCHAR(32)  NOT NULL COMMENT '数据源ID',
  source_key       VARCHAR(64)  NOT NULL COMMENT '需求内数据源键（default=存量单源；新绑定按规则唯一）',
  source_config    JSON         DEFAULT NULL COMMENT '绑定层采集参数与业务变量值',
  sort_no          INT          NOT NULL DEFAULT 1 COMMENT '排序号',
  status           VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  create_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (demand_source_id),
  UNIQUE KEY uk_demand_source_key (demand_id, source_key),
  KEY idx_ds_demand (demand_id),
  KEY idx_ds_source (source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='需求-数据源绑定表';

ALTER TABLE collect_job
  ADD COLUMN demand_source_id VARCHAR(32) DEFAULT NULL COMMENT '关联的需求数据源绑定ID' AFTER source_id,
  ADD COLUMN source_key VARCHAR(64) DEFAULT NULL COMMENT '需求内数据源键（冗余，展示与分表用）' AFTER demand_source_id,
  ADD KEY idx_job_demand_source (demand_source_id);

-- 回填：存量单源需求生成默认绑定（source_key='default'，采集参数沿用 collect_demand.source_config）
INSERT IGNORE INTO demand_source (demand_source_id, tenant_id, demand_id, source_id, source_key, source_config, sort_no, status)
SELECT CONCAT('ds_', LEFT(MD5(CONCAT(d.demand_id, '|', d.source_id)), 24)),
       'default',
       d.demand_id,
       d.source_id,
       'default',
       d.source_config,
       1,
       '启用'
FROM collect_demand d
WHERE d.source_id IS NOT NULL AND d.source_id <> '' AND d.is_deleted = 0;

-- 回填：存量任务挂接到对应默认绑定
UPDATE collect_job j
JOIN demand_source ds ON ds.demand_id = j.demand_id AND ds.source_id = j.source_id AND ds.source_key = 'default'
SET j.demand_source_id = ds.demand_source_id,
    j.source_key = ds.source_key
WHERE j.demand_source_id IS NULL;
