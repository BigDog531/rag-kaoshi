package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Chunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * 文本块 Repository：F3 开始写入 chunk；向量检索留给 F5 用 native SQL 扩展。
 */
public interface ChunkRepository extends JpaRepository<Chunk, Long> {

    List<Chunk> findByDocumentIdOrderByChunkIndexAsc(Long documentId);

    long countByDocumentId(Long documentId);

    /** 文档列表投影：只取 documentId 与块数，避免加载全部块实体。 */
    interface ChunkCountView {
        Long getDocumentId();

        long getChunkCount();
    }

    /** 列表接口一次 GROUP BY 取回所有块数，避免逐文档 count 的 N+1。 */
    @Query("""
            select c.documentId as documentId, count(c) as chunkCount
            from Chunk c
            where c.documentId in :documentIds
            group by c.documentId
            """)
    List<ChunkCountView> countByDocumentIds(@Param("documentIds") Collection<Long> documentIds);

    /** 重解析前批量删旧块；flushAutomatically 保证“先删旧、再插新”的顺序。 */
    @Modifying(flushAutomatically = true)
    @Query("delete from Chunk c where c.documentId = :documentId")
    void deleteByDocumentId(@Param("documentId") Long documentId);
}
