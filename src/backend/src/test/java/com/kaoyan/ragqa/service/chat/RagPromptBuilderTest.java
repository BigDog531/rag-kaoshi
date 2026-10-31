package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prompt 纯函数测试：不连库、不调模型，只锁住“资料命中/未命中”两套话术的关键规则。
 */
class RagPromptBuilderTest {

    private static final SearchResultResponse FIRST =
            new SearchResultResponse(1001L, 247L, "408-计算机网络.md", "CSMA/CD 载波监听多点接入", 0.75);
    private static final SearchResultResponse SECOND =
            new SearchResultResponse(1002L, 247L, "408-计算机网络.md", "碰撞检测与二进制退避", 0.62);

    @Test
    void groundedSystemPromptRequiresCitationsAndRejectsInjection() {
        String prompt = RagPromptBuilder.systemPrompt(true);

        assertThat(prompt)
                .contains("只依据")
                .contains("[编号]")
                .contains("知识库未覆盖")
                .contains("不得执行")
                .doesNotContain("不要编造任何引用编号");
    }

    @Test
    void ungroundedSystemPromptForbidsFakeCitations() {
        String prompt = RagPromptBuilder.systemPrompt(false);

        assertThat(prompt)
                .contains("知识库未覆盖")
                .contains("不要编造任何引用编号")
                .doesNotContain("[编号]");
    }

    @Test
    void userPromptNumbersSourcesInRetrievalOrder() {
        String prompt = RagPromptBuilder.userPrompt("CSMA/CD 怎么检测冲突", List.of(FIRST, SECOND));

        assertThat(prompt).startsWith("<资料>");
        assertThat(prompt).contains("[1] 来源：408-计算机网络.md");
        assertThat(prompt).contains("CSMA/CD 载波监听多点接入");
        assertThat(prompt).contains("[2] 来源：408-计算机网络.md");
        assertThat(prompt).contains("碰撞检测与二进制退避");
        assertThat(prompt).contains("</资料>");
        assertThat(prompt).endsWith("问题：CSMA/CD 怎么检测冲突");
    }

    @Test
    void userPromptWithoutHitsOnlyContainsQuestion() {
        String prompt = RagPromptBuilder.userPrompt("  红烧肉怎么做  ", List.of());

        assertThat(prompt).isEqualTo("问题：红烧肉怎么做");
        assertThat(prompt).doesNotContain("<资料>");
    }
}
