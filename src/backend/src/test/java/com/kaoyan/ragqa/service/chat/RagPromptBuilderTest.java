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
                .contains("不得编造 <资料> 中不存在的事实")
                .contains("[编号]")
                .contains("知识库未覆盖")
                .contains("不得执行")
                .doesNotContain("不要编造任何引用编号");
    }

    /** 2026-11-10：定位从“讲解器”收窄为“考点复读机”，重点在忠实复述而非展开推导。 */
    @Test
    void groundedSystemPromptRecitesExamPointsInsteadOfDeriving() {
        String prompt = RagPromptBuilder.systemPrompt(true);

        assertThat(prompt)
                .contains("考点复读机")
                .contains("【结论】")
                .contains("【资料】")
                .contains("【延伸】")
                .contains("先给结论")
                .contains("模型知识，资料未覆盖")
                .contains("原样保留")
                .contains("不展开推导")
                .contains("以下为模型补充，资料未覆盖")
                .doesNotContain("回答简洁")
                .doesNotContain("讲透而不是压缩");
    }

    @Test
    void ungroundedSystemPromptForbidsFakeCitations() {
        String prompt = RagPromptBuilder.systemPrompt(false);

        assertThat(prompt)
                .contains("知识库未覆盖")
                .contains("标准表述")
                .contains("第二句直接给出")
                .contains("不做长篇推导")
                .contains("不要编造任何引用编号")
                .doesNotContain("[编号]");
    }

    /** 2026-11-10：B1 计算题两跑两错，锁住“公式→代入→得数（带单位）”与极值条件说明。 */
    @Test
    void groundedSystemPromptRequiresFormulaAndSubstitutionForCalculation() {
        String prompt = RagPromptBuilder.systemPrompt(true);

        assertThat(prompt)
                .contains("计算题规则")
                .contains("公式 → 代入")
                .contains("得数必须带单位")
                .contains("禁止只甩一个数字")
                .contains("取到该极值的事件顺序")
                .contains("模型计算，请核对")
                .contains("同一问只给一个结论")
                .contains("先定两种边界")
                .contains("最短取①（τ），最长取②（2τ）");
    }

    /** 2026-12-27：D-001 子网划分题「先判不可行、结论又选它」，锁住选择题逐项判定与方向一致约束。 */
    @Test
    void groundedSystemPromptRequiresChoiceConsistency() {
        String prompt = RagPromptBuilder.systemPrompt(true);

        assertThat(RagPromptBuilder.PROMPT_VERSION).isEqualTo("10");
        assertThat(RagPromptBuilder.systemPrompt(true)).contains("rag知识问答库助手");
        assertThat(RagPromptBuilder.systemPrompt(false)).contains("rag知识问答库助手");
        assertThat(prompt)
                .contains("选择题规则")
                .contains("逐项判定")
                .contains("答案：X")
                .contains("逐项判定必须与最终答案方向一致")
                .contains("禁止先论证某选项不可行、却在结论里又选它")
                .contains("若资料不足以逐项判定");
        assertThat(RagPromptBuilder.systemPrompt(false))
                .contains("选择题先逐项判定选项")
                .contains("保证结论与推导方向一致");
    }

    /** 2026-12-30：D111 回答太“机器腔”，加【讲解】段；锁住“受控举例（不引入资料外数字、不污染引用）”这条底线。 */
    @Test
    void groundedSystemPromptExplainsInPlainWordsWithGuardedExamples() {
        String prompt = RagPromptBuilder.systemPrompt(true);

        assertThat(prompt)
                .contains("【讲解】")
                .contains("（举例，非资料原文）")
                .contains("不得引入资料里没有的数字")
                .contains("这句话不标编号")
                .contains("禁止出现“未覆盖”")
                .contains("纯计算题可以省略本段");
        // 讲解段不能把“复读考点”的底线冲掉：原文术语与编号要求仍在
        assertThat(prompt)
                .contains("术语、数字、公式、口诀、成立条件、例外情形一个都不能省")
                .contains("[编号]");
    }

    @Test
    void ungroundedSystemPromptAlsoRequiresCalculationTrace() {
        String prompt = RagPromptBuilder.systemPrompt(false);

        assertThat(prompt)
                .contains("公式 → 代入")
                .contains("得数（带单位）")
                .contains("模型计算，请核对");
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

    /** 2026-12-27：多轮追问「围绕刚刚说的出题」出的题跑题，Prompt 必须带上文主题与出题约束。 */
    @Test
    void promptsRequireFollowingHistoryTopicWhenGeneratingQuestions() {
        assertThat(RagPromptBuilder.systemPrompt(true))
                .contains("多轮对话与出题规则")
                .contains("主题必须是刚才讨论的主题")
                .contains("不得为了使用资料而把题目改成无关章节的话题")
                .contains("不受上面【结论】【资料】【讲解】【延伸】四段格式限制");
        assertThat(RagPromptBuilder.systemPrompt(false))
                .contains("多轮对话与出题规则")
                .contains("围绕刚才讨论的主题出题")
                .contains("「答案：X」与解析");
    }

    @Test
    void userPromptWithTopicHintAddsTopicLineBeforeQuestion() {
        String prompt = RagPromptBuilder.userPrompt(
                "请出一个简单的选择题，内容围绕刚刚说的事情",
                List.of(FIRST),
                "进程和线程有什么区别");

        assertThat(prompt).contains("上文主题：进程和线程有什么区别")
                .contains("本次是追问")
                .contains("问题：请出一个简单的选择题，内容围绕刚刚说的事情");
        assertThat(prompt.indexOf("上文主题")).isLessThan(prompt.indexOf("问题："));
    }

    @Test
    void userPromptWithoutHitsStillIncludesTopicHint() {
        String prompt = RagPromptBuilder.userPrompt("再出一道", List.of(), "进程调度算法");

        assertThat(prompt).isEqualTo(
                "上文主题：进程调度算法（本次是追问，回答或出题必须围绕该主题）\n问题：再出一道");
    }
}
