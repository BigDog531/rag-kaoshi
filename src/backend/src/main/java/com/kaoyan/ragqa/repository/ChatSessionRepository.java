package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.ChatSession;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 聊天会话 Repository：会话归属校验必须带 userId。
 */
public interface ChatSessionRepository extends JpaRepository<ChatSession, Long> {

    Optional<ChatSession> findByIdAndUserId(Long id, Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);
}
