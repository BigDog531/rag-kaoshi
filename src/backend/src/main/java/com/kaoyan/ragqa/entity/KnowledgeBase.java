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
 * 知识库表：每条记录代表一个独立知识库（如"四大件"、"数学"）。
 * 多知识库并存，资料互不串味——document / chunk 都通过 knowledge_base_id 挂到这里。
 */
@Entity
@Table(name = "knowledge_base")
public class KnowledgeBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属用户：行级隔离的唯一入口；document / chunk 通过 knowledge_base_id 派生归属。 */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 同一用户内唯一；数据库唯一索引是 (user_id, name)，不同用户可以同名。 */
    @Column(nullable = false, length = 100)
    private String name;

    @Column
    private String description;

    /** 内容版本号：文档进入/离开可检索集合时 +1，用于让旧问答缓存失效。 */
    @Column(name = "index_version", nullable = false)
    private Long indexVersion = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public KnowledgeBase() {
    }

    public KnowledgeBase(Long userId, String name, String description) {
        this.userId = userId;
        this.name = name;
        this.description = description;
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

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getIndexVersion() {
        return indexVersion;
    }

    public void setIndexVersion(Long indexVersion) {
        this.indexVersion = indexVersion;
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
        if (!(o instanceof KnowledgeBase that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
