-- =====================================================================
-- 富文本内嵌图片：与需求附件共用存储，用 purpose 区分展示位置
-- purpose=image 的附件不在「需求附件」列表中展示，仅由正文 img 引用。
-- =====================================================================

ALTER TABLE demand_attachment
  ADD COLUMN purpose VARCHAR(16) NOT NULL DEFAULT 'attachment'
  COMMENT 'attachment=需求附件，image=富文本内嵌图片' AFTER draft_key;
