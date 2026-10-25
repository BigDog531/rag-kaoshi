package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.ChatSession;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 聊天会话 Repository：F1 阶段空接口。
 * F7 多轮会话实现时再扩展（如 findByKnowledgeBaseIdOrderByCreatedAtDesc）。
 */
public interface ChatSessionRepository extends JpaRepository<ChatSession, Long> {
}
