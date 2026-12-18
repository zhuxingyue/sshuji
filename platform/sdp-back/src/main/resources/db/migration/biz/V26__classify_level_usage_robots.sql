-- =====================================================================
-- 迭代二收口：数据分类分级、用途与共享限制、数据出境管控、Robots 遵从（FR-08）
-- 目标数据库：MySQL 5.7.33（不使用 8.0 专有语法）；前向脚本，升级前需备份
-- =====================================================================

-- ---------- 1. 字段数据分级（脱敏规则维度） ----------
-- 公开：不脱敏；内部：现行默认行为（非明文角色脱敏，role_scope 可收窄）；
-- 敏感：默认全员脱敏（含管理者/数据治理者）；机密：入库加密 + 默认全员遮蔽，仅 role_scope 显式授权角色可见明文
ALTER TABLE desensitize_rule
  ADD COLUMN security_level VARCHAR(16) NOT NULL DEFAULT '内部'
  COMMENT '字段数据分级：公开/内部/敏感/机密' AFTER role_scope;

-- ---------- 2. 需求级用途与共享限制、数据出境评估 ----------
ALTER TABLE collect_demand
  ADD COLUMN usage_limit VARCHAR(255) DEFAULT NULL
    COMMENT '允许用途（逗号分隔）：内部分析/报表统计/模型训练/对外服务/二次交易；空=不限制' AFTER auth_basis,
  ADD COLUMN share_scope VARCHAR(16) NOT NULL DEFAULT '部门内'
    COMMENT '共享范围上限：仅本人/部门内/跨部门/对外共享' AFTER usage_limit,
  ADD COLUMN cross_border TINYINT(1) NOT NULL DEFAULT 0
    COMMENT '是否涉及数据出境：0=否 1=是' AFTER share_scope,
  ADD COLUMN cross_border_status VARCHAR(16) NOT NULL DEFAULT '未评估'
    COMMENT '出境安全评估：未评估/待评估/已通过/未通过' AFTER cross_border,
  ADD COLUMN cross_border_note VARCHAR(255) DEFAULT NULL
    COMMENT '出境评估结论与依据' AFTER cross_border_status;

-- ---------- 3. 数据源 Robots 遵从（网页 / 接口类数据源） ----------
ALTER TABLE data_source
  ADD COLUMN robots_url VARCHAR(255) DEFAULT NULL
    COMMENT 'robots.txt 地址（网页/接口类数据源自动推导）' AFTER min_interval,
  ADD COLUMN robots_result VARCHAR(16) NOT NULL DEFAULT '未校验'
    COMMENT 'Robots 校验结果：未校验/允许/禁止/不适用' AFTER robots_url,
  ADD COLUMN robots_detail VARCHAR(512) DEFAULT NULL
    COMMENT 'Robots 校验摘要（命中的规则与抓取地址）' AFTER robots_result,
  ADD COLUMN robots_checked_time DATETIME(3) DEFAULT NULL
    COMMENT '最近一次 Robots 校验时间' AFTER robots_detail;

-- ---------- 4. 导出记录：用途 / 共享范围 / 出境声明 / 最高分级 ----------
ALTER TABLE export_record
  ADD COLUMN purpose VARCHAR(64) DEFAULT NULL
    COMMENT '导出用途：内部分析/报表统计/模型训练/对外服务/二次交易' AFTER user_id,
  ADD COLUMN share_scope VARCHAR(16) DEFAULT NULL
    COMMENT '本次共享范围：仅本人/部门内/跨部门/对外共享' AFTER purpose,
  ADD COLUMN cross_border TINYINT(1) NOT NULL DEFAULT 0
    COMMENT '本次导出是否出境：0=否 1=是' AFTER share_scope,
  ADD COLUMN max_level VARCHAR(16) DEFAULT NULL
    COMMENT '本次导出涉及的最高数据分级：公开/内部/敏感/机密；未命中分级规则时为空' AFTER cross_border;
