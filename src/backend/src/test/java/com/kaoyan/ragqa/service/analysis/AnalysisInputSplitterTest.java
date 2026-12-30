package com.kaoyan.ragqa.service.analysis;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisInputSplitterTest {

    @Test
    void splitsByRoleMarkers() {
        String text = """
                题目：为什么 CSMA/CD 不能用于全双工交换式以太网？
                回答：因为全双工没有冲突，CSMA/CD 的冲突检测没有意义。
                我的作答：冲突检测依赖共享介质。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("为什么 CSMA/CD 不能用于全双工交换式以太网？");
        assertThat(result.externalAnswer()).isEqualTo("因为全双工没有冲突，CSMA/CD 的冲突检测没有意义。");
        assertThat(result.userAnswer()).isEqualTo("冲突检测依赖共享介质。");
    }

    @Test
    void supportsMarkdownBoldAndHeadingMarkers() {
        String text = """
                ## 题目：PPP 帧的透明传输怎么做？
                **答**：PPP 使用字节填充，遇到 0x7E 转义。
                **我的答案**：插入转义字节。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("PPP 帧的透明传输怎么做？");
        assertThat(result.externalAnswer()).isEqualTo("PPP 使用字节填充，遇到 0x7E 转义。");
        assertThat(result.userAnswer()).isEqualTo("插入转义字节。");
    }

    @Test
    void splitsBySeparatorLines() {
        String text = """
                滑动窗口协议的核心是什么？
                ---
                核心是发送窗口和接收窗口共同限制未确认帧的数量。
                ---
                我写的是窗口大小固定不变。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_SEPARATORS);
        assertThat(result.question()).isEqualTo("滑动窗口协议的核心是什么？");
        assertThat(result.externalAnswer()).contains("发送窗口和接收窗口");
        assertThat(result.userAnswer()).contains("窗口大小固定不变");
    }

    @Test
    void fallsBackToParagraphs() {
        String text = """
                什么是 CSMA/CA 的退避算法？
                
                它使用二进制指数退避，竞争窗口随重传次数翻倍。
                
                还需要在发送前先监听信道。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_PARAGRAPHS);
        assertThat(result.question()).isEqualTo("什么是 CSMA/CA 的退避算法？");
        assertThat(result.externalAnswer()).contains("二进制指数退避").contains("先监听信道");
        assertThat(result.userAnswer()).isEmpty();
    }

    @Test
    void keepsQuestionWhenMarkersOutOfOrder() {
        String text = """
                我的作答：先监听再发送。
                题目：CSMA/CA 为什么不能完全避免冲突？
                答：因为无线信道存在隐藏站问题。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.question()).isEqualTo("CSMA/CA 为什么不能完全避免冲突？");
        assertThat(result.externalAnswer()).isEqualTo("因为无线信道存在隐藏站问题。");
        assertThat(result.userAnswer()).isEqualTo("先监听再发送。");
    }

    @Test
    void usesLeadingTextAsQuestionWhenQuestionMarkerMissing() {
        String text = """
                请判断下面这段回答：
                回答：TCP 和 UDP 都是可靠传输协议。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.question()).isEqualTo("请判断下面这段回答：");
        assertThat(result.externalAnswer()).isEqualTo("TCP 和 UDP 都是可靠传输协议。");
    }

    @Test
    void doesNotTreatProseColonAsMarker() {
        String text = "答案是：A 和 B 都正确，因为两者描述的是同一机制。";

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_PARAGRAPHS);
        assertThat(result.question()).isEqualTo(text);
        assertThat(result.externalAnswer()).isEmpty();
    }

    @Test
    void splitsLeadingQuestionLineFromFollowingExplanation() {
        String text = """
                进程是什么
                进程（Process）是操作系统对正在运行的程序的一种抽象，简单说就是程序的一次执行实例。程序是静态的代码文件，进程是动态的、被加载到内存中并正在执行的状态。
                
                核心构成：
                
                地址空间：进程看到的独立内存空间，包括代码段、数据段、堆和栈。
                
                进程控制块（PCB）：操作系统内核中记录进程信息的数据结构。
                
                为什么需要进程：
                
                进程提供了隔离性和抽象：一个进程崩溃通常不会直接破坏其他进程的内存。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_LEADING_QUESTION);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer())
                .startsWith("进程（Process）是操作系统对正在运行的程序的一种抽象")
                .contains("核心构成：")
                .contains("进程控制块（PCB）")
                .contains("为什么需要进程：");
        assertThat(result.userAnswer()).isEmpty();
    }

    @Test
    void stripsMarkdownHeadingFromLeadingQuestionLine() {
        String text = """
                ## 进程和线程的区别是什么？
                进程是资源分配的基本单位，线程是 CPU 调度的基本单位。
                
                线程共享进程的地址空间。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_LEADING_QUESTION);
        assertThat(result.question()).isEqualTo("进程和线程的区别是什么？");
        assertThat(result.externalAnswer())
                .startsWith("进程是资源分配的基本单位")
                .contains("线程共享进程的地址空间");
    }

    @Test
    void doesNotSplitLeadingStatementSentenceFromParagraph() {
        String text = """
                进程是程序的一次执行实例。
                它包含地址空间和进程控制块。
                
                补充说明。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_PARAGRAPHS);
        assertThat(result.question()).startsWith("进程是程序的一次执行实例。");
        assertThat(result.externalAnswer()).isEqualTo("补充说明。");
    }

    /** D98：带「我的作答：」的标准粘贴格式，首行短问句作题目、后续解释归入待判定栏。 */
    @Test
    void splitsLeadingQuestionBeforeUserAnswerMarker() {
        String text = """
                进程是什么
                进程（Process）是操作系统对正在运行的程序的一种抽象，是资源分配的基本单位。
                我的作答：进程是静态的指令集合，程序运行时才变成进程。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer())
                .startsWith("进程（Process）是操作系统对正在运行的程序的一种抽象");
        assertThat(result.userAnswer()).isEqualTo("进程是静态的指令集合，程序运行时才变成进程。");
    }

    @Test
    void prependsLeadingExplanationBeforeExternalSection() {
        String text = """
                进程是什么
                先看定义：进程是程序的一次执行。
                回答：进程是资源分配的基本单位。
                我的作答：进程是静态代码。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer())
                .isEqualTo("先看定义：进程是程序的一次执行。\n进程是资源分配的基本单位。");
        assertThat(result.userAnswer()).isEqualTo("进程是静态代码。");
    }

    @Test
    void keepsMultiLineLeadingStatementAsQuestionBeforeMarkers() {
        String text = """
                进程是程序的一次执行实例。
                它包含地址空间和进程控制块。
                我的作答：进程是静态的指令集合。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question())
                .isEqualTo("进程是程序的一次执行实例。\n它包含地址空间和进程控制块。");
        assertThat(result.externalAnswer()).isEmpty();
        assertThat(result.userAnswer()).isEqualTo("进程是静态的指令集合。");
    }

    /** D102：用户口语写「我的回答：」也要归到「我的作答」栏，不能混进待判定内容。 */
    @Test
    void treatsMyReplyMarkerAsUserAnswer() {
        String text = """
                进程是什么
                “进程”是计算机科学里的一个核心概念：进程是操作系统对一个正在运行的程序的一种抽象。
                可以从几个角度理解：
                1. 程序是静态的，进程是动态的。
                一句话总结：进程就是正在运行的程序及其上下文和资源。
                我的回答：是进程
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer())
                .contains("进程是操作系统对一个正在运行的程序的一种抽象")
                .contains("一句话总结")
                .doesNotContain("我的回答")
                .doesNotContain("是进程\n");
        assertThat(result.userAnswer()).isEqualTo("是进程");
    }

    /** D104：没写冒号的「我的作答是…」也要归到我的作答栏，不能留在待判定内容里。 */
    @Test
    void treatsMyAnswerWithoutColonAsUserAnswer() {
        String text = """
                进程是什么
                进程（Process）是操作系统对一个正在运行的程序的一种抽象。
                一句话总结：进程就是"正在运行的程序"及其运行所需的全部上下文和资源。
                我的作答是进程是哈哈哈哈
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer())
                .contains("一句话总结")
                .doesNotContain("我的作答")
                .doesNotContain("哈哈哈哈");
        assertThat(result.userAnswer()).isEqualTo("进程是哈哈哈哈");
    }

    /** 「我的回答是：…」这种「是 + 冒号」混着来的写法也兼容。 */
    @Test
    void treatsMyReplyWithShiColonAsUserAnswer() {
        String text = """
                进程是什么
                进程是资源分配的基本单位。
                我的回答是：是进程
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer()).isEqualTo("进程是资源分配的基本单位。");
        assertThat(result.userAnswer()).isEqualTo("是进程");
    }

    /** D105：作答写在句尾「…，这是我的作答」也要拆到我的作答栏。 */
    @Test
    void treatsTrailingThisIsMyAnswerAsUserAnswer() {
        String text = """
                进程是什么
                进程是操作系统对一个正在运行的程序的一种抽象。
                一句话总结：进程就是"正在运行的程序"及其运行所需的全部上下文和资源。
                进程是哈哈哈哈哈哈，这是我的作答
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_MARKERS);
        assertThat(result.question()).isEqualTo("进程是什么");
        assertThat(result.externalAnswer())
                .contains("一句话总结")
                .doesNotContain("这是我的作答")
                .doesNotContain("哈哈哈哈哈哈");
        assertThat(result.userAnswer()).isEqualTo("进程是哈哈哈哈哈哈");
    }

    @Test
    void handlesEmptyInput() {
        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split("   ");

        assertThat(result.question()).isEmpty();
        assertThat(result.externalAnswer()).isEmpty();
        assertThat(result.userAnswer()).isEmpty();
        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_PARAGRAPHS);
    }

    @Test
    void singleSeparatorYieldsTwoSections() {
        String text = """
                以太网最小帧长是多少？
                ===
                64 字节，由冲突检测的最远往返时延决定。
                """;

        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);

        assertThat(result.strategy()).isEqualTo(AnalysisInputSplitter.STRATEGY_SEPARATORS);
        assertThat(result.question()).isEqualTo("以太网最小帧长是多少？");
        assertThat(result.externalAnswer()).contains("64 字节");
        assertThat(result.userAnswer()).isEmpty();
    }
}
