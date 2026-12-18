-- 空批次告警规则：首次执行未取到数据时提示检查 SQL 条件（避免"执行成功但无结果"静默）
INSERT IGNORE INTO alert_rule (rule_id, rule_name, metric, threshold, level, notify_channel, repeat_interval, status) VALUES
('ar_empty_batch', '首次采集无数据', 'empty_batch', '{"firstBatchOnly":true}', 'P2', '["LOG"]', 1800, '启用');
