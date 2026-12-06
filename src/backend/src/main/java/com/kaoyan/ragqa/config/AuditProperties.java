package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 覆盖审计参数（D46）：文档入库完成后自动跑，不再依赖手动执行测试。
 *
 * data-dir 同时放金标与报告：本地开发默认指向 docs/proof/retrieval-audit，
 * Docker 里由 compose 挂载并覆盖为 /audit。目录不存在或金标缺失时只跳过、不报警，
 * 避免在没配金标的环境里产生大量误报。
 */
@ConfigurationProperties(prefix = "app.audit")
public record AuditProperties(boolean enabled, String dataDir, String goldFile, double recallFloor) {

    public AuditProperties {
        if (dataDir == null || dataDir.isBlank()) {
            dataDir = "../../docs/proof/retrieval-audit";
        }
        if (goldFile == null || goldFile.isBlank()) {
            goldFile = "gold-408-network.json";
        }
        if (recallFloor < 0 || recallFloor > 1) {
            throw new IllegalArgumentException("app.audit.recall-floor 必须在 0..1 之间，当前为: " + recallFloor);
        }
    }
}
