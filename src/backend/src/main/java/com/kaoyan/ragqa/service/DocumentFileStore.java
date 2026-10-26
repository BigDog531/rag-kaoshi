package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.service.parse.DocumentParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 上传目录的路径解析与物理删除。
 * storage_path 来自数据库也不能直接信任，必须 normalize 后校验仍在根目录内，防止路径穿越。
 */
@Component
public class DocumentFileStore {

    private static final Logger log = LoggerFactory.getLogger(DocumentFileStore.class);

    private final Path root;

    public DocumentFileStore(@Value("${app.upload.dir}") String uploadDir) {
        this.root = Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    public Path resolve(String storagePath) {
        Path file = root.resolve(storagePath).normalize();
        if (!file.startsWith(root)) {
            throw new DocumentParseException("文件路径非法，无法解析");
        }
        return file;
    }

    /** 删除失败只记日志、不回滚数据库：库已无记录时留个孤儿文件比留坏数据风险小。 */
    public void deleteQuietly(String storagePath) {
        try {
            Path file = root.resolve(storagePath).normalize();
            if (!file.startsWith(root)) {
                log.warn("拒绝删除越界路径: {}", storagePath);
                return;
            }
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("删除磁盘文件失败: path={}", storagePath, e);
        }
    }
}
