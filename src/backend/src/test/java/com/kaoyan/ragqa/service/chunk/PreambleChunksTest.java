package com.kaoyan.ragqa.service.chunk;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 说明块识别（D115）：资料开头 H1 下那段 `>` 说明是检索噪声，正文块与纯文本块不能误杀。
 */
class PreambleChunksTest {

    @Test
    void recognizesTypicalPreambleBlock() {
        String text = """
                408 数据结构 · 图（存储结构 / BFS 与 DFS / 最小生成树）
                > 适用：408 考研数据结构复习资料
                > 标注规则：标【补充】的段落为学习补充，不是课件原文。
                > 本资料已覆盖：图的基本概念与术语；拓扑排序；关键路径。
                > 待补充：无（408 大纲图部分已覆盖）。""";

        assertThat(PreambleChunks.isPreamble(text)).isTrue();
    }

    @Test
    void recognizesContinuationChunkOfPreamble() {
        String text = """
                408 操作系统 · 内存管理（连续分配 / 分页分段 / 虚拟内存 / 页面置换）
                OPT/FIFO/LRU/CLOCK/改进 CLOCK 与 Belady 异常；
                抖动与工作集；
                内存映射文件。
                > 待补充：无（408 大纲内存管理部分已覆盖）。""";

        assertThat(PreambleChunks.isPreamble(text)).isTrue();
    }

    @Test
    void recognizesPreambleWithSourceNote() {
        String text = """
                408 计算机网络 · 网络层补充（BGP / SDN / IP 组播）
                网、CIDR、ARP、DHCP 见《408 计算机网络 · 网络层》；
                本文件只补独立章节，避免重复。
                > 2026-12 增补来源：王道《计算机网络》要点总结；
                标【补充】的仍为学习补充，不是课件原文。""";

        assertThat(PreambleChunks.isPreamble(text)).isTrue();
    }

    @Test
    void recognizesPurposeBlockOfSummaryDocument() {
        String text = """
                408 计算机网络 · 概念总述
                > 用途：给高频概念一段「一屏能读完」的总述，回答「什么是 X」这类提问。
                > 事实全部取自本库同名科目的分章资料。""";

        assertThat(PreambleChunks.isPreamble(text)).isTrue();
    }

    @Test
    void keepsNormalBodyChunkEvenWithQuoteLine() {
        String text = """
                408 数据结构 · 图（存储结构 / BFS 与 DFS） > 1. 图结构 > 1.1 图的基本概念与术语
                - 图 G = (V, E)：V 是顶点集，E 是边集。
                > 注意：来源：本文整理自课程资料。""";

        assertThat(PreambleChunks.isPreamble(text)).isFalse();
    }

    @Test
    void keepsSummaryBodyChunkUnderSecondLevelHeading() {
        String text = """
                408 计算机网络 · 概念总述 > IPv4 概述
                IPv4 是 TCP/IP 体系网络层的核心协议，地址共 32 bit。""";

        assertThat(PreambleChunks.isPreamble(text)).isFalse();
    }

    @Test
    void keepsPlainTextChunksWithoutHeadingPath() {
        assertThat(PreambleChunks.isPreamble("第一块")).isFalse();
        assertThat(PreambleChunks.isPreamble("CSMA/CD 是载波监听多点接入/碰撞检测协议。")).isFalse();
        assertThat(PreambleChunks.isPreamble("载波监听\n这是纯文本的第二行")).isFalse();
    }

    @Test
    void handlesNullAndBlank() {
        assertThat(PreambleChunks.isPreamble(null)).isFalse();
        assertThat(PreambleChunks.isPreamble("   ")).isFalse();
        assertThat(PreambleChunks.isPreamble("\n> 适用：空标题")).isFalse();
    }
}