-- =====================================================================
-- 需求登记增强：需求说明富文本 + 需求附件
-- 富文本以 HTML 存储，服务端按白名单清洗（见 HtmlSanitizer）；
-- 附件对象存 MinIO（sdp-attachment 桶）或本地目录，仅记录引用与元数据。
-- =====================================================================

ALTER TABLE collect_demand
  ADD COLUMN description_html MEDIUMTEXT DEFAULT NULL COMMENT '需求说明富文本（HTML，服务端已白名单清洗）' AFTER remark;

CREATE TABLE IF NOT EXISTS demand_attachment (
  attachment_id VARCHAR(32)  NOT NULL COMMENT '附件ID',
  demand_id     VARCHAR(32)  DEFAULT NULL COMMENT '关联需求；登记草稿态为空',
  draft_key     VARCHAR(64)  DEFAULT NULL COMMENT '登记页草稿会话键，需求提交后置空',
  file_name     VARCHAR(255) NOT NULL COMMENT '原始文件名',
  file_key      VARCHAR(512) NOT NULL COMMENT '存储引用（对象 key 或本地路径）',
  content_type  VARCHAR(128) DEFAULT NULL COMMENT 'MIME 类型',
  file_size     BIGINT       NOT NULL DEFAULT 0 COMMENT '字节数',
  uploader_id   VARCHAR(32)  DEFAULT NULL COMMENT '上传人',
  create_time   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  is_deleted    TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (attachment_id),
  KEY idx_demand (demand_id),
  KEY idx_draft (draft_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='需求附件表';
