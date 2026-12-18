-- =====================================================================
-- 修复：需求「变更」升级版本时未复制字段映射，导致新版本字段清单为空
-- 为当前版本缺失字段映射、但历史版本存在映射的需求补齐当前版本映射
-- =====================================================================

INSERT IGNORE INTO field_mapping
  (mapping_id, demand_id, version, result_field, source_field, table_key, data_type,
   transform_rule, validate_rule, default_value, is_required, biz_meaning, create_time, update_time)
SELECT
  CONCAT('M', SUBSTRING(MD5(CONCAT(d.demand_id, ':', d.version, ':', m.table_key, ':', m.result_field)), 1, 31)),
  d.demand_id,
  d.version,
  m.result_field,
  m.source_field,
  m.table_key,
  m.data_type,
  m.transform_rule,
  m.validate_rule,
  m.default_value,
  m.is_required,
  m.biz_meaning,
  m.create_time,
  NOW(3)
FROM collect_demand d
JOIN (
  SELECT fm.demand_id, MAX(fm.version) AS prev_version
  FROM field_mapping fm
  JOIN collect_demand d2 ON d2.demand_id = fm.demand_id AND fm.version < d2.version
  GROUP BY fm.demand_id
) lv ON lv.demand_id = d.demand_id
JOIN field_mapping m ON m.demand_id = d.demand_id AND m.version = lv.prev_version;
