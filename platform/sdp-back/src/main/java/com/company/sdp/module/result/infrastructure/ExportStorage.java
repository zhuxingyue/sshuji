package com.company.sdp.module.result.infrastructure;

/**
 * 导出文件存储端口：MinIO 可用时上传对象存储，否则落本地目录（开发/降级）。
 */
public interface ExportStorage {

    /** 存储文件并返回引用（对象 key 或本地路径）。 */
    String store(String key, byte[] content, String contentType);

    /** 生成 30 分钟有效的下载地址。 */
    String downloadUrl(String key);
}
