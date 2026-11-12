package com.kaoyan.ragqa.service.retrieval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 多题拆分的纯单元测试：不启动 Spring、不连数据库。 */
class MultiQuestionSplitterTest {

    @Test
    void splitsFourNumberedQuestions() {
        String input = """
                1. 下列关于 CSMA/CD 的说法，正确的是（ ）
                A. 采用载波监听 B. 采用碰撞检测 C. 用于共享式以太网 D. 以上都对
                2. 下列关于虚电路的说法，正确的是（ ）
                A. 需要建立连接 B. 分组按序到达 C. 每个分组携带完整地址 D. 以上都不对
                3. 某网络 192.168.9.0/24 划分为三个子网，不可能是另外两个子网之一的是（ ）
                A. 192.168.9.0/25 B. 192.168.9.0/26 C. 192.168.9.192/26 D. 192.168.9.192/27
                4. 下列关于 IPv6 的说法，正确的是（ ）
                A. 地址长度 128 位 B. 支持自动配置 C. 首部固定 40 字节 D. 以上都对
                """;

        List<String> parts = MultiQuestionSplitter.split(input, 6);

        assertThat(parts).hasSize(4);
        assertThat(parts.get(0)).startsWith("1.").contains("CSMA/CD");
        assertThat(parts.get(3)).contains("IPv6");
    }

    @Test
    void doesNotSplitSingleQuestionContainingSlash() {
        String input = "下列关于 TCP/IP 协议栈的说法，正确的是（ ）A. 四层模型 B. 五层模型 C. 七层模型 D. 以上都不对";

        List<String> parts = MultiQuestionSplitter.split(input, 6);

        assertThat(parts).hasSize(1);
        assertThat(parts.get(0)).isEqualTo(input);
    }

    @Test
    void doesNotSplitWhenOnlyOneMarker() {
        String input = """
                1. 下列说法正确的是（ ）
                A. 选项一
                B. 选项二
                C. 选项三
                D. 选项四
                """;

        assertThat(MultiQuestionSplitter.split(input, 6)).hasSize(1);
    }

    @Test
    void capsPartsAtMaxAndMergesRemainder() {
        String input = """
                1. 第一道题的题干足够长，可以单独成段（ ）
                2. 第二道题的题干足够长，可以单独成段（ ）
                3. 第三道题的题干足够长，可以单独成段（ ）
                4. 第四道题的题干足够长，可以单独成段（ ）
                5. 第五道题的题干足够长，可以单独成段（ ）
                6. 第六道题的题干足够长，可以单独成段（ ）
                7. 第七道题的题干足够长，可以单独成段（ ）
                8. 第八道题的题干足够长，可以单独成段（ ）
                """;

        List<String> parts = MultiQuestionSplitter.split(input, 6);

        assertThat(parts).hasSize(6);
        assertThat(parts.get(5)).contains("第七道").contains("第八道");
    }

    @Test
    void returnsEmptyForBlankInput() {
        assertThat(MultiQuestionSplitter.split(null, 6)).isEmpty();
        assertThat(MultiQuestionSplitter.split("   ", 6)).isEmpty();
    }

    @Test
    void keepsPreambleWithFirstPart() {
        String input = """
                帮我看看下面几道题：
                1. 第一道题的题干足够长，可以单独成段（ ）
                2. 第二道题的题干足够长，可以单独成段（ ）
                """;

        List<String> parts = MultiQuestionSplitter.split(input, 6);

        assertThat(parts).hasSize(2);
        assertThat(parts.get(0)).contains("帮我看看下面几道题").contains("第一道题");
    }
}
