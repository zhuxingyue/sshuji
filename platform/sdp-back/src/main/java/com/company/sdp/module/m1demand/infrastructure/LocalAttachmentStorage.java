package com.company.sdp.module.m1demand.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本地附件存储（sdp.minio.enabled=false 时启用），文件落在 ./data/attachments。
 * 开发/降级环境下下载地址为本地绝对路径，仅用于返回引用。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "sdp.minio.enabled", havingValue = "false")
public class LocalAttachmentStorage implements AttachmentStorage {

    private final Path baseDir = Paths.get(System.getProperty("user.dir"), "data", "attachments");

    @Override
    public String store(String key, byte[] content, String contentType) {
        try {
            Path target = baseDir.resolve(key);
            Files.createDirectories(target.getParent());
            Files.write(target, content);
            return target.toString();
        } catch (Exception e) {
            throw new IllegalStateException("附件写入失败：" + e.getMessage(), e);
        }
    }

    @Override
    public byte[] read(String key) {
        try {
            return Files.readAllBytes(Paths.get(key));
        } catch (Exception e) {
            throw new IllegalStateException("附件读取失败：" + e.getMessage(), e);
        }
    }

    @Override
    public String downloadUrl(String key) {
        return "file://" + key;
    }
}
