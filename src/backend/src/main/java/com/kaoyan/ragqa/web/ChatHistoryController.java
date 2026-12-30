package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.chat.ChatHistoryService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.ChatMessageHistoryResponse;
import com.kaoyan.ragqa.web.dto.ChatSessionSummaryResponse;
import com.kaoyan.ragqa.web.dto.UpdateSessionRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话历史接口：聊天页左侧会话列表 + 刷新/切换会话时恢复消息 + 删除会话。
 * 所有查询都按当前登录用户过滤，删别人的会话返回 404。
 */
@RestController
@RequestMapping("/api")
public class ChatHistoryController {

    private final ChatHistoryService chatHistoryService;

    public ChatHistoryController(ChatHistoryService chatHistoryService) {
        this.chatHistoryService = chatHistoryService;
    }

    @GetMapping("/knowledge-bases/{kbId}/sessions")
    public List<ChatSessionSummaryResponse> sessions(@CurrentUser AuthUser user,
                                                    @PathVariable Long kbId,
                                                    @RequestParam(required = false) Integer limit,
                                                    @RequestParam(required = false) Integer offset,
                                                    @RequestParam(required = false) String q) {
        return chatHistoryService.listSessions(kbId, user.id(), limit, offset, q);
    }

    @PutMapping("/sessions/{sessionId}")
    public ChatSessionSummaryResponse rename(@CurrentUser AuthUser user,
                                             @PathVariable Long sessionId,
                                             @RequestBody(required = false) UpdateSessionRequest request) {
        return chatHistoryService.renameSession(
                sessionId, user.id(), request == null ? null : request.title());
    }

    @GetMapping("/sessions/{sessionId}/messages")
    public List<ChatMessageHistoryResponse> messages(@CurrentUser AuthUser user,
                                                     @PathVariable Long sessionId) {
        return chatHistoryService.listMessages(sessionId, user.id());
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSession(@CurrentUser AuthUser user, @PathVariable Long sessionId) {
        chatHistoryService.deleteSession(sessionId, user.id());
    }
}
