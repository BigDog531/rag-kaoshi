package com.kaoyan.ragqa.service.retrieval;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * D47 每章通过数 N 的口径：ceil(0.85 × 可锚定题数)，最少 1；无样本为 0。
 * 纯函数测试，不启动 Spring、不连数据库，CI 默认可跑。
 */
class RetrievalAuditChapterTargetTest {

    @Test
    void 每章通过数按护栏向上取整() {
        assertThat(RetrievalAuditService.chapterTarget(13, 0.85)).isEqualTo(12);
        assertThat(RetrievalAuditService.chapterTarget(18, 0.85)).isEqualTo(16);
        assertThat(RetrievalAuditService.chapterTarget(3, 0.85)).isEqualTo(3);
        assertThat(RetrievalAuditService.chapterTarget(2, 0.85)).isEqualTo(2);
        assertThat(RetrievalAuditService.chapterTarget(1, 0.85)).isEqualTo(1);
    }

    @Test
    void 无可锚定样本时通过数为零() {
        assertThat(RetrievalAuditService.chapterTarget(0, 0.85)).isZero();
        assertThat(RetrievalAuditService.chapterTarget(-1, 0.85)).isZero();
    }
}
