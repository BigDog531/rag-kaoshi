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
 * “改配置即换模型”的请求体证据在 OpenAiCompatChatModelTest 里用 Mock 校验。
 */
class LlmProviderSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class, OpenAiCompatChatModel.class)
            .withPropertyValues(
                    "app.llm.provider=deepseek",
                    "app.llm.base-url=http://llm.test",
                    "app.llm.api-key=test-key",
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
            assertThat(context.getBean(ChatModel.class).model()).isEqualTo("deepseek-chat");
            assertThat(context.getBean(ChatModel.class).supportsStreaming()).isTrue();
        });
    }

    @Test
    void switchingModelByConfigChangesAdapterModel() {
        runner.withPropertyValues("app.llm.model=glm-4-flash", "app.llm.provider=zhipu")
                .run(context -> {
                    assertThat(context).hasSingleBean(ChatModel.class);
                    assertThat(context.getBean(ChatModel.class).model()).isEqualTo("glm-4-flash");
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
    void blankApiKeyDoesNotBlockStartupButFailsOnFirstCall() {
        runner.withPropertyValues("app.llm.api-key=")
                .run(context -> {
                    ChatModel chatModel = context.getBean(ChatModel.class);
                    assertThat(chatModel.model()).isEqualTo("deepseek-chat");
                    assertThatThrownBy(() -> chatModel.chat(ChatRequest.of("你好")))
                            .isInstanceOf(ChatException.class)
                            .hasMessageContaining("LLM_API_KEY");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LlmProperties.class)
    static class PropertiesConfig {
    }
}
