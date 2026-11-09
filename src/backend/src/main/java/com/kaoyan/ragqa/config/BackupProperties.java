package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * F10 备份包限制：整包大小、包内单文件大小、包内条目数。
 * 单文件上限与 {@code DocumentStorageService} 的 20MB 保持一致，导入时逐份校验。
 */
@ConfigurationProperties(prefix = "app.backup")
public record BackupProperties(long maxPackageMb, int maxFileMb, int maxFiles) {
}
