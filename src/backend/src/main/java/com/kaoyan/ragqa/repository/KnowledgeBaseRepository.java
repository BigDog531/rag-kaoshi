package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 知识库 Repository：所有查询都必须带 userId，避免越权。
 */
public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBase, Long> {

    List<KnowledgeBase> findAllByUserIdOrderByIdAsc(Long userId);

    Optional<KnowledgeBase> findByIdAndUserId(Long id, Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);

    Optional<KnowledgeBase> findByNameAndUserId(String name, Long userId);
}
