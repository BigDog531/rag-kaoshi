package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

/**
 * 0.95 阈值的校准工具：跑真实的本地 embedding，打印同义/无关问法的余弦相似度。
 * 不做硬断言——阈值是产品取舍，结论写进 docs/proof/f11-cache-calibration.md。
 * 依赖本地 90MB bge 模型文件，CI 不下载：另打 real-model 标签以随 -DexcludedGroups=real-model 排除；
 * 手动执行：-Dgroups=calibration
 */
@Tag("calibration")
@Tag("real-model")
@SpringBootTest
class QaCacheThresholdCalibrationTest {

    private static final double THRESHOLD = 0.95;

    private static final List<String[]> SYNONYMS = List.of(
            new String[] {"什么是 CSMA/CD？", "CSMA/CD 是什么意思"},
            new String[] {"TCP 三次握手的过程", "请描述 TCP 建立连接的三次握手"},
            new String[] {"进程和线程的区别", "进程与线程有什么不同"},
            new String[] {"死锁的四个必要条件", "产生死锁需要哪些条件"},
            new String[] {"什么是虚拟内存", "虚拟内存的概念是什么"},
            new String[] {"快速排序的时间复杂度", "快排的时间复杂度是多少"},
            new String[] {"数据库的三大范式", "数据库范式有哪几个"},
            new String[] {"HTTP 和 HTTPS 的区别", "HTTPS 比 HTTP 多了什么"},
            new String[] {"什么是僵尸进程", "僵尸进程是什么意思"},
            new String[] {"二叉树的遍历方式", "二叉树有哪几种遍历"});

    private static final List<String[]> UNRELATED = List.of(
            new String[] {"什么是 CSMA/CD？", "进程和线程的区别"},
            new String[] {"TCP 三次握手的过程", "快速排序的时间复杂度"},
            new String[] {"死锁的四个必要条件", "什么是僵尸进程"},
            new String[] {"什么是虚拟内存", "HTTP 和 HTTPS 的区别"},
            new String[] {"数据库的三大范式", "二叉树的遍历方式"},
            new String[] {"快速排序的时间复杂度", "什么是 CSMA/CD？"},
            new String[] {"进程和线程的区别", "数据库的三大范式"},
            new String[] {"什么是僵尸进程", "虚拟内存的概念是什么"},
            new String[] {"二叉树的遍历方式", "TCP 建立连接为什么需要三次握手"},
            new String[] {"HTTP 和 HTTPS 的区别", "死锁需要满足什么条件"});

    @Autowired
    private EmbeddingService embeddingService;

    @Test
    void printCalibrationTable() {
        int synonymHits = 0;
        System.out.println("=== 同义问法（应尽量命中 0.95）===");
        System.out.printf("%-4s %-8s %-6s %s%n", "序号", "相似度", "命中", "问法");
        for (int i = 0; i < SYNONYMS.size(); i++) {
            String[] pair = SYNONYMS.get(i);
            double score = cosine(embeddingService.embed(pair[0]), embeddingService.embed(pair[1]));
            boolean hit = score >= THRESHOLD;
            synonymHits += hit ? 1 : 0;
            System.out.printf("%-4d %-8.4f %-6s %s ↔ %s%n",
                    i + 1, score, hit ? "是" : "否", pair[0], pair[1]);
        }

        int falseHits = 0;
        System.out.println("=== 无关问法（不应命中 0.95）===");
        for (int i = 0; i < UNRELATED.size(); i++) {
            String[] pair = UNRELATED.get(i);
            double score = cosine(embeddingService.embed(pair[0]), embeddingService.embed(pair[1]));
            boolean hit = score >= THRESHOLD;
            falseHits += hit ? 1 : 0;
            System.out.printf("%-4d %-8.4f %-6s %s ↔ %s%n",
                    i + 1, score, hit ? "是" : "否", pair[0], pair[1]);
        }

        System.out.printf("=== 汇总：同义命中 %d/%d，无关误命中 %d/%d，阈值 %.2f ===%n",
                synonymHits, SYNONYMS.size(), falseHits, UNRELATED.size(), THRESHOLD);
    }

    private static double cosine(float[] left, float[] right) {
        double dot = 0;
        double leftNorm = 0;
        double rightNorm = 0;
        for (int i = 0; i < left.length; i++) {
            dot += left[i] * right[i];
            leftNorm += left[i] * left[i];
            rightNorm += right[i] * right[i];
        }
        if (leftNorm == 0 || rightNorm == 0) {
            return 0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }
}
