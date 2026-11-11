package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.repository.EvalRepository;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 自动评分：解析、夹取、单条失败不拖垮整轮，且只写自动字段。 */
@ExtendWith(MockitoExtension.class)
class EvalAutoScoreRunnerTest {

    private static final ResolvedLlmConfig JUDGE = new ResolvedLlmConfig(
            1L, "默认模型",
            new LlmConfig("deepseek", "https://api.deepseek.com/v1", "sk-test",
                    "deepseek-chat", null, null),
            null, null);

    @Mock
    private EvalRepository repository;
    @Mock
    private LlmGateway llmGateway;

    private EvalAutoScoreRunner runner;

    @BeforeEach
    void setUp() {
        runner = new EvalAutoScoreRunner(repository, llmGateway);
    }

    @Test
    void writesScoreAndReasonForEachResult() {
        when(repository.listScorableResults(7L, 1L)).thenReturn(List.of(row(101L, "回答 A")));
        when(llmGateway.chat(any(LlmCallContext.class), any(ChatRequest.class), eq(JUDGE)))
                .thenReturn(new ChatResult("{\"score\":4,\"reason\":\"要点基本完整\"}",
                        "deepseek-chat", false));

        runner.run(7L, 1L, 9L, JUDGE);

        verify(repository).updateAutoScore(101L, 1L, 4, "要点基本完整");
        verify(repository).finishAutoScore(7L, "SUCCEEDED");
    }

    @Test
    void keepsOtherResultsWhenOneJudgeCallFails() {
        when(repository.listScorableResults(7L, 1L))
                .thenReturn(List.of(row(101L, "回答 A"), row(102L, "回答 B")));
        when(llmGateway.chat(any(LlmCallContext.class), any(ChatRequest.class), eq(JUDGE)))
                .thenReturn(new ChatResult("{\"score\":5,\"reason\":\"完整\"}", "deepseek-chat", false))
                .thenThrow(new IllegalStateException("上游 500"));

        runner.run(7L, 1L, 9L, JUDGE);

        verify(repository).updateAutoScore(101L, 1L, 5, "完整");
        verify(repository).updateAutoScore(eq(102L), eq(1L), isNull(),
                org.mockito.ArgumentMatchers.contains("自动评分失败"));
        verify(repository).finishAutoScore(7L, "PARTIAL");
    }

    @Test
    void marksFailedWhenJudgeReturnsGarbage() {
        when(repository.listScorableResults(7L, 1L)).thenReturn(List.of(row(101L, "回答")));
        when(llmGateway.chat(any(LlmCallContext.class), any(ChatRequest.class), eq(JUDGE)))
                .thenReturn(new ChatResult("抱歉，我无法评分", "deepseek-chat", false));

        runner.run(7L, 1L, 9L, JUDGE);

        verify(repository).updateAutoScore(eq(101L), eq(1L), isNull(),
                org.mockito.ArgumentMatchers.contains("不是 JSON"));
        verify(repository).finishAutoScore(7L, "FAILED");
    }

    @Test
    void clampsOutOfRangeScores() {
        assertThat(EvalAutoScoreRunner.parseVerdict("{\"score\":9,\"reason\":\"ok\"}").score())
                .isEqualTo(5);
        assertThat(EvalAutoScoreRunner.parseVerdict("{\"score\":0,\"reason\":\"ok\"}").score())
                .isEqualTo(1);
        assertThat(EvalAutoScoreRunner.parseVerdict(
                "```json\n{\"score\":3,\"reason\":\"还行\"}\n```").reason()).isEqualTo("还行");
    }

    @Test
    void rejectsVerdictWithoutScore() {
        assertThatThrownBy(() -> EvalAutoScoreRunner.parseVerdict("{\"reason\":\"忘了分数\"}"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("score");
        assertThatThrownBy(() -> EvalAutoScoreRunner.parseVerdict(""))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void includesQuestionReferenceAndAnswerInPrompt() {
        String prompt = EvalAutoScoreRunner.buildUserPrompt(row(101L, "我的回答"));

        assertThat(prompt).contains("什么是中断").contains("参考答案：CPU 暂停").contains("我的回答");
    }

    private static EvalRepository.ResultRow row(Long id, String answer) {
        return new EvalRepository.ResultRow(
                id, 1L, 1, "第一章", "什么是中断", "参考答案：CPU 暂停当前程序", "档案A",
                "deepseek-chat", answer, true, "[]", 10, 5, new BigDecimal("0.001"),
                100, true, null, null, null, null, null);
    }
}
