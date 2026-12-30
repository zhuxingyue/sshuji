-- =====================================================================
-- 数据服务（采集服务）可配置目录：
-- 1) collection_service：数据服务（平台）配置表
-- 2) collection_service_action：服务功能（接口）配置表，含请求方式/参数位置/参数定义/结果表定义
-- 3) 权限：collection-service:view（所有角色只读）/ collection-service:manage（仅管理员维护）
-- 4) 将原硬编码的 9 个采集平台与 25 个功能接口初始化入库，后续通过页面维护
-- =====================================================================

CREATE TABLE IF NOT EXISTS collection_service (
  service_id   VARCHAR(64)  NOT NULL COMMENT '数据服务ID',
  service_code VARCHAR(64)  NOT NULL COMMENT '服务编码（原 catalog platform，如 feigua）',
  service_name VARCHAR(128) NOT NULL COMMENT '服务名称',
  description  VARCHAR(512) DEFAULT NULL COMMENT '说明',
  status       VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  sort_no      INT          NOT NULL DEFAULT 0 COMMENT '排序',
  owner_id     VARCHAR(32)  DEFAULT NULL COMMENT '创建人ID',
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (service_id),
  UNIQUE KEY uk_collection_service_code (service_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='数据服务（采集服务）配置';

CREATE TABLE IF NOT EXISTS collection_service_action (
  action_id             VARCHAR(64)  NOT NULL COMMENT '功能ID',
  service_id            VARCHAR(64)  NOT NULL COMMENT '所属数据服务ID',
  action_code           VARCHAR(128) NOT NULL COMMENT '功能编码（原 catalog action，如 room/data）',
  action_name           VARCHAR(128) NOT NULL COMMENT '功能名称',
  description           VARCHAR(512) DEFAULT NULL COMMENT '功能说明',
  endpoint              VARCHAR(255) NOT NULL COMMENT '触发接口路径',
  status_path           VARCHAR(255) DEFAULT NULL COMMENT '任务状态查询路径',
  http_method           VARCHAR(16)  NOT NULL DEFAULT 'GET' COMMENT '请求方式：GET/POST/PUT/PATCH/DELETE',
  param_location        VARCHAR(16)  NOT NULL DEFAULT 'QUERY' COMMENT '参数位置：QUERY/BODY',
  status_only           TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否仅状态查询（不产出结果表）',
  wait_timeout_seconds  INT          DEFAULT NULL COMMENT '等待任务完成超时（秒）',
  poll_interval_seconds INT          DEFAULT NULL COMMENT '轮询间隔（秒）',
  params_json           TEXT         DEFAULT NULL COMMENT '参数定义 JSON 数组',
  result_tables_json    TEXT         DEFAULT NULL COMMENT '结果表定义 JSON 数组',
  status                VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  sort_no               INT          NOT NULL DEFAULT 0 COMMENT '排序',
  create_time           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (action_id),
  UNIQUE KEY uk_collection_service_action (service_id, action_code),
  KEY idx_collection_service (service_id),
  KEY idx_collection_action_endpoint (endpoint)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='数据服务功能接口配置';

-- 权限点：数据服务目录查看（所有角色）/ 维护（仅管理员）
INSERT IGNORE INTO sys_permission (perm_id, perm_code, perm_name, perm_type, data_scope) VALUES
('p_collection_service_view',   'collection-service:view',   '数据服务查看', 'FUNC', 'ALL'),
('p_collection_service_manage', 'collection-service:manage', '数据服务管理', 'FUNC', 'ALL');

INSERT IGNORE INTO sys_role_permission (role_id, perm_id) VALUES
('r_admin', 'p_collection_service_view'),
('r_admin', 'p_collection_service_manage');

INSERT IGNORE INTO sys_role_permission (role_id, perm_id)
SELECT role_id, 'p_collection_service_view' FROM sys_role;

-- 初始化数据服务（原 CollectionServiceCatalog 硬编码 9 个平台）
INSERT IGNORE INTO collection_service (service_id, service_code, service_name, description, status, sort_no) VALUES
('CS_feigua',             'feigua',             '飞瓜智投',       '抖音直播经营分析数据（飞瓜智投）', '启用', 1),
('CS_doudian',            'doudian',            '抖店',           '抖店商城活动/营销工具/热点榜数据', '启用', 2),
('CS_jxlm',               'jxlm',               '精选联盟',       '精选联盟订单与团长服务费数据（支持按店铺补采）', '启用', 3),
('CS_luopan',             'luopan',             '抖音罗盘',       '抖音罗盘商品卡/直播间数据及历史补采', '启用', 4),
('CS_feiguashuju',        'feiguashuju',        '飞瓜数据',       '行业榜单数据（小店销售榜）', '启用', 5),
('CS_jingdong',           'jingdong',           '京东直播',       '京东直播内容分析与流量渠道数据', '启用', 6),
('CS_pinduoduo',          'pinduoduo',          '拼多多',         '拼多多直播数据（总览 + 场次商品明细）', '启用', 7),
('CS_taobao',             'taobao',             '淘宝直播',       '淘宝直播达人榜/内容分析数据', '启用', 8),
('CS_collectionService',  'collectionService',  '采集服务状态',   '采集执行服务自身存活与运行状态接口（collectionService，不产出业务数据）', '启用', 9);

-- 初始化服务功能（原 CollectionServiceCatalog + CollectionResultTables 硬编码 25 个接口）
INSERT IGNORE INTO collection_service_action
(action_id, service_id, action_code, action_name, description, endpoint, status_path, http_method, param_location, status_only, wait_timeout_seconds, poll_interval_seconds, params_json, result_tables_json, status, sort_no) VALUES
('CSA_feigua_room_data', 'CS_feigua', 'room/data', '直播间数据采集', '采集飞瓜智投直播间数据', '/collection/fg/room/data', '/collection/fg/room/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"fg_live_room_analyze_room","name":"直播间分析-直播间","incrementalColumn":"id"},{"table":"fg_live_room_analyze_console","name":"直播间分析-诊断指标","incrementalColumn":"id"},{"table":"fg_live_room_analyze_portrait","name":"直播间分析-用户画像","incrementalColumn":"id"},{"table":"fg_live_room_analyze_flow","name":"直播间分析-流量来源","incrementalColumn":"id"},{"table":"fg_live_room_analyze_video","name":"直播间分析-直播视频","incrementalColumn":"id"},{"table":"fg_live_room_analyze_reflection","name":"直播间分析-直播复盘","incrementalColumn":"id"},{"table":"fg_live_room_analyze_keywords","name":"直播间分析-评论关键词","incrementalColumn":"id"}]', '启用', 1),
('CSA_feigua_schedule_data', 'CS_feigua', 'schedule/data', '团队排班数据采集', '采集飞瓜智投团队排班数据', '/collection/fg/schedule/data', '/collection/fg/room/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"fg_live_anchor_schedule","name":"团队排班","incrementalColumn":"id"}]', '启用', 2),
('CSA_feigua_product_anchor_channel', 'CS_feigua', 'product/anchor/channel', '商品/主播/渠道采集', '采集飞瓜商品、主播、渠道数据', '/collection/fg/product/anchor/channel', '/collection/fg/room/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"fg_live_comprehensive_performance","name":"综合表现/主播榜","incrementalColumn":"index_id"},{"table":"fg_live_account_product","name":"账号商品","incrementalColumn":"id"},{"table":"fg_live_room_info_data","name":"直播间信息","incrementalColumn":"id"}]', '启用', 3),
('CSA_doudian_mall_activity_data', 'CS_doudian', 'mall/activity/data', '商城运营活动采集', '采集抖店商城运营活动数据', '/collection/dd/mall/activity/data', '/collection/dd/activity/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔，留空采集全部","required":false,"type":"text"}]', '[{"table":"dd_apply_data_product","name":"活动报名商品","incrementalColumn":"id"},{"table":"dd_apply_activity_product","name":"活动商品明细","incrementalColumn":"id"},{"table":"dd_apply_activity_summary","name":"活动数据汇总","incrementalColumn":"id"}]', '启用', 1),
('CSA_doudian_market_activity_data', 'CS_doudian', 'market/activity/data', '营销工具活动采集', '采集抖店营销工具活动数据', '/collection/dd/market/activity/data', '/collection/dd/activity/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔，留空采集全部","required":false,"type":"text"}]', '[{"table":"dd_activity_data","name":"商城活动","incrementalColumn":"id"},{"table":"dd_activity_data_product","name":"商城活动商品","incrementalColumn":"id"}]', '启用', 2),
('CSA_doudian_hot_spot_data', 'CS_doudian', 'hot/spot/data', '短视频热点榜采集', '采集抖店短视频热点榜数据', '/collection/dd/hot/spot/data', '/collection/dd/activity/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"dd_hot_spot_data","name":"短视频热点榜","incrementalColumn":"id"}]', '启用', 3),
('CSA_jxlm_order_data', 'CS_jxlm', 'order/data', '联盟订单采集', '采集精选联盟订单数据', '/collection/jxlm/order/data', '/collection/jxlm/order/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"dd_order_data_shop","name":"联盟订单-店铺","incrementalColumn":"id"},{"table":"dd_order_data_server","name":"联盟订单-服务费","incrementalColumn":"id"}]', '启用', 1),
('CSA_jxlm_order_data_supplement', 'CS_jxlm', 'order/data/supplement', '联盟订单补采', '按店铺白名单补采精选联盟订单数据', '/collection/jxlm/order/data/supplement', '/collection/jxlm/order/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔，留空补采全部","required":false,"type":"text"}]', '[{"table":"dd_order_data_shop","name":"联盟订单-店铺","incrementalColumn":"id"},{"table":"dd_order_data_server","name":"联盟订单-服务费","incrementalColumn":"id"}]', '启用', 2),
('CSA_luopan_product_card', 'CS_luopan', 'product/card', '商品卡流量复盘', '采集罗盘商品卡流量复盘数据', '/collection/lp/product/card', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_lp_product_card_flow_data","name":"商品卡流量复盘","incrementalColumn":"id"}]', '启用', 1),
('CSA_luopan_live_room_detail', 'CS_luopan', 'live/room/detail', '直播间列表采集', '采集罗盘直播间列表数据', '/collection/lp/live/room/detail', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_lp_live_room_data","name":"直播间列表","incrementalColumn":"id"}]', '启用', 2),
('CSA_luopan_product_live_data', 'CS_luopan', 'product/live/data', '商品+直播间采集', '同一店铺一次采集商品卡与直播间数据', '/collection/lp/product/live/data', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_lp_product_card_flow_data","name":"商品卡流量复盘","incrementalColumn":"id"},{"table":"live_lp_live_room_data","name":"直播间列表","incrementalColumn":"id"}]', '启用', 3),
('CSA_luopan_supplement_product_card', 'CS_luopan', 'supplement/product/card', '补采商品卡数据', '按店铺/日期区间补采商品卡数据', '/collection/lp/supplement/product/card', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔","required":false,"type":"text"},{"name":"date","label":"日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"begin_date","label":"开始日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"end_date","label":"结束日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"}]', '[{"table":"live_lp_product_card_flow_data","name":"商品卡流量复盘","incrementalColumn":"id"}]', '启用', 4),
('CSA_luopan_supplement_live_room_detail', 'CS_luopan', 'supplement/live/room/detail', '补采直播间数据', '按店铺/日期区间补采直播间数据', '/collection/lp/supplement/live/room/detail', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔","required":false,"type":"text"},{"name":"date","label":"日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"begin_date","label":"开始日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"end_date","label":"结束日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"}]', '[{"table":"live_lp_live_room_data","name":"直播间列表","incrementalColumn":"id"}]', '启用', 5),
('CSA_luopan_supplement_product_live_data', 'CS_luopan', 'supplement/product/live/data', '补采商品+直播数据', '按店铺/日期区间补采商品卡与直播间数据', '/collection/lp/supplement/product/live/data', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔","required":false,"type":"text"},{"name":"date","label":"日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"begin_date","label":"开始日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"end_date","label":"结束日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"}]', '[{"table":"live_lp_product_card_flow_data","name":"商品卡流量复盘","incrementalColumn":"id"},{"table":"live_lp_live_room_data","name":"直播间列表","incrementalColumn":"id"}]', '启用', 6),
('CSA_luopan_supplement_product_live_data_v1', 'CS_luopan', 'supplement/product/live/data/v1', '按天区间补采', '按开始/结束日期逐天补采商品卡与直播间数据', '/collection/lp/supplement/product/live/data/v1', '/collection/lp/luoPan/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"shops","label":"店铺白名单","placeholder":"多个店铺名逗号分隔","required":false,"type":"text"},{"name":"start","label":"开始日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"},{"name":"end","label":"结束日期","placeholder":"YYYY/MM/DD","required":false,"type":"text"}]', '[{"table":"live_lp_product_card_flow_data","name":"商品卡流量复盘","incrementalColumn":"id"},{"table":"live_lp_live_room_data","name":"直播间列表","incrementalColumn":"id"}]', '启用', 7),
('CSA_feiguashuju_shop_cost_week', 'CS_feiguashuju', 'shop/cost/week', '小店销售周榜', '采集飞瓜数据小店销售周榜', '/collection/fgsj/shop/cost/week', '/collection/fgsj/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_fgsj_shop_cost","name":"小店销售周榜","incrementalColumn":"id"}]', '启用', 1),
('CSA_feiguashuju_shop_cost_month', 'CS_feiguashuju', 'shop/cost/month', '小店销售月榜', '采集飞瓜数据小店销售月榜', '/collection/fgsj/shop/cost/month', '/collection/fgsj/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_fgsj_shop_cost","name":"小店销售月榜","incrementalColumn":"id"}]', '启用', 2),
('CSA_jingdong_analyze_data', 'CS_jingdong', 'analyze/data', '直播内容分析采集', '采集京东直播内容分析数据', '/collection/jdzb/analyze/data', '/collection/jdzb/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_jdzb_content_live_all","name":"直播整体数据","incrementalColumn":"id"},{"table":"live_jdzb_content_flow_channel","name":"流量渠道数据","incrementalColumn":"id"}]', '启用', 1),
('CSA_jingdong_analyze_supplement_data', 'CS_jingdong', 'analyze/supplement/data', '直播内容分析补采', '按日期逐天补采京东直播数据（需填开始日期）', '/collection/jdzb/analyze/supplement/data', '/collection/jdzb/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"users","label":"店铺名称关键词","placeholder":"按店铺名称包含匹配，留空采集全部","required":false,"type":"text"},{"name":"start","label":"开始日期","placeholder":"YYYY-MM-DD","required":true,"type":"text"},{"name":"end","label":"结束日期","placeholder":"YYYY-MM-DD，留空补到当天","required":false,"type":"text"}]', '[{"table":"live_jdzb_content_live_all","name":"直播整体数据","incrementalColumn":"id"},{"table":"live_jdzb_content_flow_channel","name":"流量渠道数据","incrementalColumn":"id"}]', '启用', 2),
('CSA_pinduoduo_real_live_data', 'CS_pinduoduo', 'real/live/data', '直播数据采集', '采集拼多多直播总览与场次商品数据', '/collection/pdd/real/live/data', '/collection/pdd/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_pdd_stream_real_stats","name":"直播实时总览","incrementalColumn":"id"},{"table":"live_pdd_live_goods_stats","name":"场次商品明细","incrementalColumn":"id"}]', '启用', 1),
('CSA_pinduoduo_supplement_real_live', 'CS_pinduoduo', 'supplement/real/live', '直播数据补采', '按账号与日期区间补采拼多多直播数据', '/collection/pdd/supplement/real/live', '/collection/pdd/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"accounts","label":"账号白名单","placeholder":"多个账号逗号分隔","required":false,"type":"text"},{"name":"start","label":"开始日期","placeholder":"YYYY-MM-DD","required":false,"type":"text"},{"name":"end","label":"结束日期","placeholder":"YYYY-MM-DD","required":false,"type":"text"}]', '[{"table":"live_pdd_stream_real_stats","name":"直播实时总览","incrementalColumn":"id"},{"table":"live_pdd_live_goods_stats","name":"场次商品明细","incrementalColumn":"id"}]', '启用', 2),
('CSA_taobao_real_live_data', 'CS_taobao', 'real/live/data', '直播数据采集', '采集淘宝直播达人与内容分析数据', '/collection/tb/real/live/data', '/collection/tb/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[]', '[{"table":"live_tb_live_real_stats","name":"淘宝直播数据","incrementalColumn":"id"}]', '启用', 1),
('CSA_taobao_supplement_real_live', 'CS_taobao', 'supplement/real/live', '直播数据补采', '按账号与日期区间补采淘宝直播数据', '/collection/tb/supplement/real/live', '/collection/tb/data/status', 'GET', 'QUERY', 0, NULL, NULL, '[{"name":"accounts","label":"账号白名单","placeholder":"多个账号逗号分隔","required":false,"type":"text"},{"name":"start","label":"开始日期","placeholder":"YYYY-MM-DD","required":false,"type":"text"},{"name":"end","label":"结束日期","placeholder":"YYYY-MM-DD","required":false,"type":"text"}]', '[{"table":"live_tb_live_real_stats","name":"淘宝直播数据","incrementalColumn":"id"}]', '启用', 2),
('CSA_collectionService_is_running', 'CS_collectionService', 'is/running', '服务存活检查', '提交一次空任务判断采集服务是否存活/空闲（code=0 表示服务可用）', '/service/status/is/running', '/service/status/data/status', 'GET', 'QUERY', 1, NULL, NULL, '[]', '[]', '启用', 1),
('CSA_collectionService_data_status', 'CS_collectionService', 'data/status', '运行状态查询', '查询 collectionService 任务是否运行中及最近起止时间', '/service/status/data/status', '/service/status/data/status', 'GET', 'QUERY', 1, NULL, NULL, '[]', '[]', '启用', 2);
