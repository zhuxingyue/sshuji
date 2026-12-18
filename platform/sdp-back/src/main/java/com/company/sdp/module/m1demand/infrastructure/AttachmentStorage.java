package com.company.sdp.module.m1demand.infrastructure;

/**
 * 需求附件存储端口：MinIO 可用时上传对象存储，否则落本地目录（开发/降级）。
 * 与结果导出存储分离，便于独立配置生命周期与权限。
 */
public interface AttachmentStorage {

    /** 存储附件并返回引用（对象 key 或本地路径）。 */
    String store(String key, byte[] content, String contentType);

    /** 读取附件内容（富文本图片内联返回用）。 */
    byte[] read(String key);

    /** 生成 30 分钟有效的下载地址。 */
    String downloadUrl(String key);
}
