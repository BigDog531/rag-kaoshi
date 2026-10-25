package com.kaoyan.ragqa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

/**
 * 文本块表：document 切分后的最小检索单元。
 *
 * 关键：F1 阶段不映射 embedding 字段。
 * 原因：Hibernate 不原生支持 pgvector 的 vector(N) 类型；
 *      F1 不读写向量（F4 才需要），暂不绑定具体方案；
 *      F4 时再决定走 pgvector-java / native query / Hibernate UserType 哪条路。
 */
@Entity
@Table(name = "chunk")
public class Chunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "knowledge_base_id", nullable = false)
    private Long knowledgeBaseId;

    @Column(name = "chunk_index", nullable = false)
    private Integer chunkIndex;

    @Column(name = "raw_text", nullable = false)
    private String rawText;

    // embedding 字段刻意不声明：见类注释

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Chunk() {
    }

    public Chunk(Long documentId, Long knowledgeBaseId, Integer chunkIndex, String rawText) {
        this.documentId = documentId;
        this.knowledgeBaseId = knowledgeBaseId;
        this.chunkIndex = chunkIndex;
        this.rawText = rawText;
    }

    /** 数据库的 DEFAULT NOW() 只在列不出现在 INSERT 时生效，Hibernate 会显式写入 null，故在此兜底。 */
    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getDocumentId() {
        return documentId;
    }

    public void setDocumentId(Long documentId) {
        this.documentId = documentId;
    }

    public Long getKnowledgeBaseId() {
        return knowledgeBaseId;
    }

    public void setKnowledgeBaseId(Long knowledgeBaseId) {
        this.knowledgeBaseId = knowledgeBaseId;
    }

    public Integer getChunkIndex() {
        return chunkIndex;
    }

    public void setChunkIndex(Integer chunkIndex) {
        this.chunkIndex = chunkIndex;
    }

    public String getRawText() {
        return rawText;
    }

    public void setRawText(String rawText) {
        this.rawText = rawText;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Chunk that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
