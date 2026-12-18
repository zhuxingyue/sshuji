package com.company.sdp.module.result.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本地导出存储（sdp.minio.enabled=false 时启用），文件落在 ./data/exports。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "sdp.minio.enabled", havingValue = "false")
public class LocalExportStorage implements ExportStorage {

    private final Path baseDir = Paths.get(System.getProperty("user.dir"), "data", "exports");

    @Override
    public String store(String key, byte[] content, String contentType) {
        try {
            Path target = baseDir.resolve(key);
            Files.createDirectories(target.getParent());
            Files.write(target, content);
            return target.toString();
        } catch (Exception e) {
            throw new IllegalStateException("导出文件写入失败：" + e.getMessage(), e);
        }
    }

    @Override
    public String downloadUrl(String key) {
        return "file://" + key;
    }
}
