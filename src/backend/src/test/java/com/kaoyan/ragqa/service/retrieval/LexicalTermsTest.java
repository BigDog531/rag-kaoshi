package com.kaoyan.ragqa.service.retrieval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 术语抽取单测：决定词面兜底拿什么去捞资料，抽错就会往上下文塞噪声（D109）。 */
class LexicalTermsTest {

    @Test
    void extractsTechnicalTermsFromColloquialQuestion() {
        // 用户真实问法：「我想知道什么是ipv4？具体内容是啥样的」
        assertThat(LexicalTerms.extract("我想知道什么是ipv4？具体内容是啥样的", 3))
                .containsExactly("ipv4");
    }

    @Test
    void keepsOriginalCasingAndDedupesCaseInsensitively() {
        assertThat(LexicalTerms.extract("IPv4 和 ipv4 有什么区别，CIDR 呢", 3))
                .containsExactly("IPv4", "CIDR");
    }

    @Test
    void splitsSlashSeparatedTerms() {
        // CSMA/CD 里的 / 不是拉丁片段的一部分，拆成两个词都能命中原文
        assertThat(LexicalTerms.extract("CSMA/CD 是怎么检测冲突的", 3))
                .containsExactly("CSMA", "CD");
    }

    @Test
    void dropsSingleLettersStopWordsAndPureNumbers() {
        assertThat(LexicalTerms.extract("what is the 408 考试重点，A 类地址怎么算", 5))
                .isEmpty();
    }

    @Test
    void respectsMaxTermsAndBlankInput() {
        assertThat(LexicalTerms.extract("TCP 与 UDP 以及 HTTP 的区别", 2))
                .containsExactly("TCP", "UDP");
        assertThat(LexicalTerms.extract("TCP 与 UDP", 0)).isEqualTo(List.of());
        assertThat(LexicalTerms.extract("   ", 3)).isEmpty();
        assertThat(LexicalTerms.extract(null, 3)).isEmpty();
    }

    @Test
    void ignoresChineseOnlyQuestion() {
        assertThat(LexicalTerms.extract("进程和线程有什么区别", 3)).isEmpty();
    }
}
