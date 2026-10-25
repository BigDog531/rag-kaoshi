package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 知识库 Repository：F1 阶段只加 findByName（验证种子数据用）。
 */
public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBase, Long> {

    Optional<KnowledgeBase> findByName(String name);
}
