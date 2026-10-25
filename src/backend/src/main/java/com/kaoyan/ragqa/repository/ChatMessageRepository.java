package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 聊天消息 Repository：F1 阶段空接口。
 * F7 多轮会话拼接历史时再扩展（如 findBySessionIdOrderByCreatedAtAsc）。
 */
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
}
