package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.chat.ChatHistoryService;
import com.kaoyan.ragqa.web.dto.ChatMessageHistoryResponse;
import com.kaoyan.ragqa.web.dto.ChatSessionSummaryResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话历史接口（F8）：聊天页左侧会话列表 + 刷新/切换会话时恢复消息 + 删除会话。
 * 删除属于写操作，需要 X-Upload-Token（未配置口令时放行）。
 */
@RestController
@RequestMapping("/api")
public class ChatHistoryController {

    private final ChatHistoryService chatHistoryService;
    private final UploadTokenGuard uploadTokenGuard;

    public ChatHistoryController(ChatHistoryService chatHistoryService,
                                 UploadTokenGuard uploadTokenGuard) {
        this.chatHistoryService = chatHistoryService;
        this.uploadTokenGuard = uploadTokenGuard;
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

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSession(@PathVariable Long sessionId,
                              @RequestHeader(value = UploadTokenGuard.HEADER,
                                      required = false) String token) {
        uploadTokenGuard.require(token);
        chatHistoryService.deleteSession(sessionId);
    }
}
