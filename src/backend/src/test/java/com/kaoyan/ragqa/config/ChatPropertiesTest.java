package com.kaoyan.ragqa.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 流式线程池参数的启动期校验：配错时宁可启动失败，也不要在运行中才发现池子不可用。
 */
class ChatPropertiesTest {

    @Test
    void acceptsValidStreamPool() {
        ChatProperties properties = new ChatProperties(2000, 12, 6000, 8, 32, 8);

        assertThat(properties.streamCoreSize()).isEqualTo(8);
        assertThat(properties.streamMaxSize()).isEqualTo(32);
        assertThat(properties.streamQueueCapacity()).isEqualTo(8);
    }

    @Test
    void rejectsCoreLargerThanMax() {
        assertThatThrownBy(() -> new ChatProperties(2000, 12, 6000, 33, 32, 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("core");
    }

    @Test
    void rejectsMaxAboveLimit() {
        assertThatThrownBy(() -> new ChatProperties(2000, 12, 6000, 8, 201, 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("200");
    }

    @Test
    void rejectsNegativeQueueCapacity() {
        assertThatThrownBy(() -> new ChatProperties(2000, 12, 6000, 8, 32, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("queue");
    }
}
