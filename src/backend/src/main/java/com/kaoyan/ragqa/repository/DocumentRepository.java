package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * 文档 Repository：
 * findByKnowledgeBaseId 供按库查询；内容哈希查询供上传去重；
 * findByKnowledgeBaseIdOrderByCreatedAtDesc 供 F3 文档列表（新的在前）；
 * findByIdForUpdate 用行锁串行化同一文档的解析/重解析/删除；
 * findIdsByStatus / markParsingAsFailed 供服务重启后的状态恢复。
 */
public interface DocumentRepository extends JpaRepository<Document, Long> {

    List<Document> findByKnowledgeBaseId(Long knowledgeBaseId);

    /** 删库前置检查：还有文档在排队/解析时禁止删除，避免后台任务写到已删的数据上。 */
    long countByKnowledgeBaseIdAndStatusIn(Long knowledgeBaseId,
                                           java.util.Collection<DocumentStatus> statuses);

    Optional<Document> findByKnowledgeBaseIdAndContentHash(Long knowledgeBaseId, String contentHash);

    List<Document> findByKnowledgeBaseIdOrderByCreatedAtDesc(Long knowledgeBaseId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Document d where d.id = :id")
    Optional<Document> findByIdForUpdate(@Param("id") Long id);

    @Query("select d.id from Document d where d.status = :status order by d.id")
    List<Long> findIdsByStatus(@Param("status") DocumentStatus status);

    /** 单条 UPDATE 收尾重启残留的 PARSING 记录，避免逐行加载实体。 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Document d
            set d.status = :failedStatus, d.errorMessage = :reason
            where d.status = :parsingStatus
            """)
    int markParsingAsFailed(@Param("parsingStatus") DocumentStatus parsingStatus,
                            @Param("failedStatus") DocumentStatus failedStatus,
                            @Param("reason") String reason);
}
