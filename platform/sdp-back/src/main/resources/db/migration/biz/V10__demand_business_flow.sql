-- =====================================================================
-- 业务主线调整：
--   需求状态改为：待审核 / 已驳回 / 开发中 / 采集中 / 已完成 / 已归档
--   开发中 = 审核通过未关联数据源；采集中 = 已关联数据源未关联任务；
--   已完成 = 已关联数据源与任务；归档仅允许已完成需求。
--   需求新增 job_id 作为「关联任务」指针，支持变更时更换任务且不重新审核。
-- 注：内置迁移器按版本号字符串排序，本脚本不依赖 V9，可安全独立执行。
-- =====================================================================

ALTER TABLE collect_demand
  ADD COLUMN job_id VARCHAR(32) NULL COMMENT '关联任务（变更可更换，无需重新审核）' AFTER source_type;

-- 回填：已有任务的需求取最新一条任务作为关联任务
UPDATE collect_demand d
SET d.job_id = (SELECT j.job_id FROM collect_job j
                WHERE j.demand_id = d.demand_id AND j.is_deleted = 0
                ORDER BY j.create_time DESC LIMIT 1)
WHERE d.job_id IS NULL
  AND EXISTS (SELECT 1 FROM collect_job j2 WHERE j2.demand_id = d.demand_id AND j2.is_deleted = 0);

-- 旧状态映射
UPDATE collect_demand SET status = '待审核' WHERE status = '新建';
UPDATE collect_demand SET status = '开发中'
WHERE status = '已生效' AND (source_id IS NULL OR source_id = '');
UPDATE collect_demand SET status = '采集中'
WHERE status IN ('已生效', '采集中') AND source_id IS NOT NULL AND source_id <> '' AND job_id IS NULL;
UPDATE collect_demand SET status = '已完成'
WHERE status IN ('已生效', '采集中') AND job_id IS NOT NULL;
-- 已完成要求已关联任务：历史上存在「有源无任务但已完成」的数据，回退为采集中
UPDATE collect_demand SET status = '采集中'
WHERE status = '已完成' AND (job_id IS NULL OR job_id = '');

ALTER TABLE collect_demand
  MODIFY COLUMN source_id VARCHAR(32) NULL COMMENT '关联数据源（审核通过后创建并关联）',
  MODIFY COLUMN source_type VARCHAR(16) NULL COMMENT 'DB/API/FILE/WEB（未关联数据源时为空）',
  MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT '待审核'
    COMMENT '待审核/已驳回/开发中/采集中/已完成/已归档';
