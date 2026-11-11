package com.kaoyan.ragqa.service.llm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TokenEstimatorTest {

    @Test
    void estimatesChineseByCharacterCount() {
        assertThat(TokenEstimator.estimate("你好世界")).isEqualTo(3);
    }

    @Test
    void estimatesAsciiByFourCharactersPerToken() {
        assertThat(TokenEstimator.estimate("abcd")).isEqualTo(1);
    }

    @Test
    void blankTextCountsAsZero() {
        assertThat(TokenEstimator.estimate("   ")).isZero();
        assertThat(TokenEstimator.estimate(null)).isZero();
    }

    @Test
    void combinesSystemHistoryAndQuestion() {
        ChatRequest request = new ChatRequest(
                "系统提示",
                "当前问题",
                null,
                List.of(ChatTurn.user("上一问"), ChatTurn.assistant("上一答")));

        ChatUsage usage = TokenEstimator.estimateUsage(request, "回答");

        assertThat(usage.inputTokens()).isGreaterThan(0);
        assertThat(usage.outputTokens()).isGreaterThan(0);
        assertThat(usage.estimated()).isTrue();
    }
}
