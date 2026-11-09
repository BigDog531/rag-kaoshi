package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.config.LlmProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 配置化切换测试：不联网、不连库，只验证 bean 装配、模型名切换与启动期校验。
 * F18 起 API Key 属于用户（随调用传入 LlmConfig），站点配置里不再有 app.llm.api-key。
 */
class LlmProviderSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class, OpenAiCompatChatModel.class)
            .withPropertyValues(
                    "app.llm.provider=deepseek",
                    "app.llm.base-url=http://llm.test",
                    "app.llm.model=deepseek-chat",
                    "app.llm.temperature=0.3",
                    "app.llm.max-tokens=1024",
                    "app.llm.timeout-ms=5000",
                    "app.llm.max-attempts=3",
                    "app.llm.backoff-ms=10");

    @Test
    void defaultContextCreatesSingleChatModel() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(ChatModel.class);
            assertThat(context.getBean(LlmProperties.class).model()).isEqualTo("deepseek-chat");
            assertThat(context.getBean(ChatModel.class).supportsStreaming()).isTrue();
        });
    }

    @Test
    void switchingModelByConfigChangesDefaultModel() {
        runner.withPropertyValues("app.llm.model=glm-4-flash", "app.llm.provider=zhipu")
                .run(context -> {
                    assertThat(context).hasSingleBean(ChatModel.class);
                    assertThat(context.getBean(LlmProperties.class).model()).isEqualTo("glm-4-flash");
                    assertThat(context.getBean(LlmProperties.class).provider()).isEqualTo("zhipu");
                });
    }

    @Test
    void rejectsOutOfRangeTemperature() {
        runner.withPropertyValues("app.llm.temperature=3")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("0..2");
                });
    }

    @Test
    void missingApiKeyInCallConfigFailsWithReadableError() {
        runner.run(context -> {
            ChatModel chatModel = context.getBean(ChatModel.class);
            LlmConfig noKey = new LlmConfig(
                    "deepseek", "http://llm.test", "", "deepseek-chat", null, null);
            assertThatThrownBy(() -> chatModel.chat(ChatRequest.of("你好"), noKey))
                    .isInstanceOf(ChatException.class)
                    .hasMessageContaining("API Key")
                    .hasMessageContaining("「API 设置」");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LlmProperties.class)
    static class PropertiesConfig {
    }
}
