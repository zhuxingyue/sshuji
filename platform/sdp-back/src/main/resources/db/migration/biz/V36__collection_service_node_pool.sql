-- =====================================================================
-- 采集服务节点池（同构多实例）：
-- 1) collection_service_node：采集执行服务实例地址池（base_url / 权重 / 启停 / 最近探测结果）
-- 2) 同构多实例下每个节点功能相同，平台按节点池健康状态加权轮询并支持触发故障转移
-- 3) 权限复用 collection-service:view / collection-service:manage（管理员维护、其他角色只读）
-- =====================================================================

CREATE TABLE IF NOT EXISTS collection_service_node (
  node_id         VARCHAR(64)  NOT NULL COMMENT '节点ID',
  node_name       VARCHAR(128) NOT NULL COMMENT '节点名称',
  base_url        VARCHAR(255) NOT NULL COMMENT '节点地址（如 http://10.0.0.1:5600）',
  weight          INT          NOT NULL DEFAULT 100 COMMENT '调度权重（越大被选中概率越高）',
  status          VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  sort_no         INT          NOT NULL DEFAULT 0 COMMENT '排序',
  remark          VARCHAR(512) DEFAULT NULL COMMENT '说明',
  last_probe_time DATETIME(3)  DEFAULT NULL COMMENT '最近探测时间',
  last_probe_ok   TINYINT(1)   DEFAULT NULL COMMENT '最近探测结果：1 正常 0 异常 NULL 未探测',
  last_latency_ms INT          DEFAULT NULL COMMENT '最近探测耗时（毫秒）',
  last_error      VARCHAR(512) DEFAULT NULL COMMENT '最近探测错误信息',
  owner_id        VARCHAR(32)  DEFAULT NULL COMMENT '创建人ID',
  create_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (node_id),
  UNIQUE KEY uk_collection_service_node_url (base_url),
  KEY idx_collection_service_node_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='采集服务节点池';
