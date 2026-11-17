package com.kaoyan.ragqa.service.quiz;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 章节路径与标签推导：标题路径优先，推不出退回文件名，标签取最细层级。 */
class QuizSourceSupportTest {

    @Test
    void derivesChapterAndTagFromHeadingPath() {
        String rawText = "第1章 操作系统 > 1.2 进程管理\n进程是资源分配的基本单位。";

        assertThat(QuizSourceSupport.chapterPath(rawText, "操作系统笔记.md"))
                .isEqualTo("第1章 操作系统 > 1.2 进程管理");
        assertThat(QuizSourceSupport.tag("第1章 操作系统 > 1.2 进程管理", "操作系统笔记.md"))
                .isEqualTo("1.2 进程管理");
    }

    @Test
    void acceptsSingleLevelHeading() {
        assertThat(QuizSourceSupport.chapterPath("进程管理\n进程是资源分配的基本单位。", "a.md"))
                .isEqualTo("进程管理");
    }

    @Test
    void fallsBackToFileNameWhenFirstLineLooksLikeProse() {
        String rawText = "进程是资源分配的基本单位，线程是 CPU 调度的基本单位。";

        assertThat(QuizSourceSupport.chapterPath(rawText, "408-操作系统.md"))
                .isEqualTo("408-操作系统");
        assertThat(QuizSourceSupport.tag(null, "408-操作系统.md")).isEqualTo("408-操作系统");
    }

    @Test
    void fallsBackToFileNameWhenFirstLineIsTooLong() {
        String rawText = "这是一个非常长的正文段落，用来模拟 PDF 抽取出来的首行并不是标题，而是连续叙述的正文内容。";

        assertThat(QuizSourceSupport.chapterPath(rawText, "计算机网络.pdf"))
                .isEqualTo("计算机网络");
    }

    @Test
    void handlesBlankRawTextAndBlankFileName() {
        assertThat(QuizSourceSupport.chapterPath(null, null)).isNull();
        assertThat(QuizSourceSupport.tag(null, " ")).isEqualTo("综合");
    }

    @Test
    void stripsPathAndExtensionFromFileName() {
        assertThat(QuizSourceSupport.chapterPath("", "D:/notes/408-网络.md")).isEqualTo("408-网络");
        assertThat(QuizSourceSupport.chapterPath("", "C:\\notes\\组成原理.docx")).isEqualTo("组成原理");
    }

    @Test
    void excerptTruncatesToTwoThousandChars() {
        String rawText = "考".repeat(2500);

        assertThat(QuizSourceSupport.excerpt(rawText)).hasSize(2000);
        assertThat(QuizSourceSupport.excerpt("  短文本  ")).isEqualTo("短文本");
    }
}
