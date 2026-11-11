package com.kaoyan.ragqa.service.llm;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmGatewayTest {

    private static final LlmConfig RAW_CONFIG = new LlmConfig(
            "deepseek", "http://llm.test", "test-key", "deepseek-chat", null, null);

    private static final ResolvedLlmConfig CONFIG =
            new ResolvedLlmConfig(5L, "档案A", RAW_CONFIG, new BigDecimal("2"), new BigDecimal("8"));
    private static final LlmCallContext CONTEXT =
            new LlmCallContext(7L, 12L, 34L, LlmCallType.CHAT_SYNC);

    private FakeChatModel chatModel;
    private LlmUsageRecorder recorder;
    private LlmGateway gateway;

    @BeforeEach
    void setUp() {
        chatModel = new FakeChatModel();
        recorder = mock(LlmUsageRecorder.class);
        gateway = new LlmGateway(chatModel, recorder);
    }

    @Test
    void recordsVendorUsageOnSuccess() {
        chatModel.result = new ChatResult("回答", "deepseek-chat", false,
                new ChatUsage(12, 5, false));

        ChatResult result = gateway.chat(CONTEXT, ChatRequest.of("你好"), CONFIG);

        assertThat(result.content()).isEqualTo("回答");
        ArgumentCaptor<ChatUsage> usage = ArgumentCaptor.forClass(ChatUsage.class);
        verify(recorder).record(eq(CONTEXT), eq(CONFIG), usage.capture(), anyInt(), eq(true), isNull());
        assertThat(usage.getValue().inputTokens()).isEqualTo(12);
        assertThat(usage.getValue().outputTokens()).isEqualTo(5);
        assertThat(usage.getValue().estimated()).isFalse();
    }

    @Test
    void estimatesWhenVendorOmitsUsage() {
        chatModel.result = new ChatResult("回答", "deepseek-chat", false);

        gateway.chat(CONTEXT, ChatRequest.of("你好"), CONFIG);

        ArgumentCaptor<ChatUsage> usage = ArgumentCaptor.forClass(ChatUsage.class);
        verify(recorder).record(eq(CONTEXT), eq(CONFIG), usage.capture(), anyInt(), eq(true), isNull());
        assertThat(usage.getValue().estimated()).isTrue();
        assertThat(usage.getValue().inputTokens()).isGreaterThan(0);
        assertThat(usage.getValue().outputTokens()).isGreaterThan(0);
    }

    @Test
    void recordsFailureAndRethrows() {
        chatModel.failure = new ChatException("上游 500");

        assertThatThrownBy(() -> gateway.chat(CONTEXT, ChatRequest.of("你好"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("上游 500");

        ArgumentCaptor<ChatUsage> usage = ArgumentCaptor.forClass(ChatUsage.class);
        verify(recorder).record(eq(CONTEXT), eq(CONFIG), usage.capture(), anyInt(), eq(false),
                contains("上游 500"));
        assertThat(usage.getValue().estimated()).isTrue();
    }

    @Test
    void recorderFailureDoesNotBreakAnswer() {
        chatModel.result = new ChatResult("回答", "deepseek-chat", false, new ChatUsage(1, 1, false));
        doThrow(new RuntimeException("数据库挂了"))
                .when(recorder).record(any(), any(), any(), anyInt(), eq(true), isNull());

        ChatResult result = gateway.chat(CONTEXT, ChatRequest.of("你好"), CONFIG);

        assertThat(result.content()).isEqualTo("回答");
    }

    @Test
    void streamRecordsUsageAfterAggregation() {
        chatModel.streamResult = new ChatResult("完整回答", "deepseek-chat", true,
                new ChatUsage(8, 3, false));

        ChatResult result = gateway.chatStream(
                new LlmCallContext(7L, 12L, 34L, LlmCallType.CHAT_STREAM),
                ChatRequest.of("你好"), CONFIG, delta -> { });

        assertThat(result.content()).isEqualTo("完整回答");
        verify(recorder).record(any(), eq(CONFIG), eq(new ChatUsage(8, 3, false)),
                anyInt(), eq(true), isNull());
    }

    @Test
    void costUsesPricePerMillionTokensAndIsZeroWhenCached() {
        ChatUsage usage = new ChatUsage(1000, 500, false);

        assertThat(LlmUsageRecorder.costOf(usage, CONFIG, false)).isEqualByComparingTo("0.006000");
        assertThat(LlmUsageRecorder.costOf(usage, CONFIG, true)).isEqualByComparingTo("0.000000");
        assertThat(LlmUsageRecorder.costOf(usage, new ResolvedLlmConfig(
                6L, "无价格", RAW_CONFIG, null, null), false)).isNull();
    }

    private static final class FakeChatModel implements ChatModel {

        private ChatResult result;
        private ChatResult streamResult;
        private RuntimeException failure;

        @Override
        public ChatResult chat(ChatRequest request, LlmConfig config) {
            if (failure != null) {
                throw failure;
            }
            return result;
        }

        @Override
        public ChatResult chatStream(ChatRequest request, LlmConfig config, Consumer<String> onDelta) {
            if (failure != null) {
                throw failure;
            }
            return streamResult;
        }

        @Override
        public boolean supportsStreaming() {
            return true;
        }
    }
}
