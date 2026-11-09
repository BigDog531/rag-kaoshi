package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 集成测试：提前验证 F3 的写入路径。
 *
 * 目的：Chunk entity 故意没有映射 embedding 字段（Hibernate 不认识 pgvector 的 vector(512)），
 * 需要确认 Hibernate 生成的 INSERT 语句不含 embedding 列时，
 * 数据库能用 DEFAULT NULL 接受这一行——而不是等到 F3 才发现报错。
 *
 * @Transactional 让每个测试方法跑完自动回滚，不会污染种子数据。
 */
@SpringBootTest
@Transactional
class ChunkRepositoryTest {

    @Autowired
    private ChunkRepository chunkRepo;

    @Autowired
    private DocumentRepository docRepo;

    @Autowired
    private KnowledgeBaseRepository kbRepo;

    @Test
    void saveChunkWithoutEmbeddingColumnWorks() {
        KnowledgeBase kb = kbRepo.findByNameAndUserId("四大件", 1L).orElseThrow();

        Document doc = docRepo.save(new Document(
                kb.getId(), "test.pdf", "/tmp/test.pdf", "0".repeat(64), DocumentStatus.PENDING));

        Chunk chunk = new Chunk(
                doc.getId(), kb.getId(), 0, "测试文本：哈希表冲突的链地址法。");

        // saveAndFlush 会真正发出 INSERT，数据库若拒绝会立刻抛异常
        Chunk saved = chunkRepo.saveAndFlush(chunk);

        assertThat(saved.getId()).isNotNull();
        assertThat(chunkRepo.findById(saved.getId())).isPresent();
    }
}
