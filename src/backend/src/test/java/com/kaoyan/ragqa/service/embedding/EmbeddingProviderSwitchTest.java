package com.kaoyan.ragqa.service.embedding;

import com.kaoyan.ragqa.config.EmbeddingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 配置化切换测试：不连库、不加载 90MB 模型，只验证 bean 条件与配置校验。
 */
class EmbeddingProviderSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class, LocalEmbeddingService.class, ApiEmbeddingService.class)
            .withPropertyValues(
                    "app.embedding.dimension=512",
                    "app.embedding.batch-size=16",
                    "app.embedding.max-attempts=3",
                    "app.embedding.backoff-ms=500",
                    "app.embedding.local.model-path=unused.onnx",
                    "app.embedding.local.tokenizer-path=unused.json",
                    "app.embedding.local.intra-op-threads=2",
                    "app.embedding.api.base-url=http://api.test/v1",
                    "app.embedding.api.api-key=test-key",
                    "app.embedding.api.model=bge-test",
                    "app.embedding.api.timeout-ms=5000");

    @Test
    void localProviderCreatesLocalService() {
        runner.withPropertyValues("app.embedding.provider=local")
                .run(context -> {
                    assertThat(context).hasSingleBean(EmbeddingService.class);
                    assertThat(context.getBean(EmbeddingService.class))
                            .isInstanceOf(LocalEmbeddingService.class);
                });
    }

    @Test
    void localIsDefaultWhenProviderMissing() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(EmbeddingService.class);
            assertThat(context.getBean(EmbeddingService.class))
                    .isInstanceOf(LocalEmbeddingService.class);
        });
    }

    @Test
    void apiProviderCreatesApiService() {
        runner.withPropertyValues("app.embedding.provider=api")
                .run(context -> {
                    assertThat(context).hasSingleBean(EmbeddingService.class);
                    assertThat(context.getBean(EmbeddingService.class))
                            .isInstanceOf(ApiEmbeddingService.class);
                });
    }

    @Test
    void rejectsUnknownProvider() {
        runner.withPropertyValues("app.embedding.provider=bogus")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("只支持 local 或 api");
                });
    }

    @Test
    void rejectsDimensionOtherThan512() {
        runner.withPropertyValues("app.embedding.provider=local", "app.embedding.dimension=1024")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("必须为 512")
                            .hasStackTraceContaining("迁移");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(EmbeddingProperties.class)
    static class PropertiesConfig {
    }
}
