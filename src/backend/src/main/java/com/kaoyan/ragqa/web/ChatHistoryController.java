package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.chat.ChatHistoryService;
import com.kaoyan.ragqa.web.dto.ChatMessageHistoryResponse;
import com.kaoyan.ragqa.web.dto.ChatSessionSummaryResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话历史接口（F8）：聊天页左侧会话列表 + 刷新/切换会话时恢复消息。
 * 只读，不提供删除会话。
 */
@RestController
@RequestMapping("/api")
public class ChatHistoryController {

    private final ChatHistoryService chatHistoryService;

    public ChatHistoryController(ChatHistoryService chatHistoryService) {
        this.chatHistoryService = chatHistoryService;
    }

    @GetMapping("/knowledge-bases/{kbId}/sessions")
    public List<ChatSessionSummaryResponse> sessions(@PathVariable Long kbId,
                                                    @RequestParam(required = false) Integer limit) {
        return chatHistoryService.listSessions(kbId, limit);
    }

    @GetMapping("/sessions/{sessionId}/messages")
    public List<ChatMessageHistoryResponse> messages(@PathVariable Long sessionId) {
        return chatHistoryService.listMessages(sessionId);
    }
}
