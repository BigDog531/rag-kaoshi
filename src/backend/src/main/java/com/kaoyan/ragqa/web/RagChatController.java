package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.service.chat.RagChatPreparation;
import com.kaoyan.ragqa.service.chat.RagChatService;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.RagChatRequest;
import com.kaoyan.ragqa.web.dto.RagChatResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * RAG 问答接口：同步 + SSE 流式。
 *
 * 路径带 kbId（与 F2/F3/F5 的 /api/knowledge-bases/{kbId}/... 一致），
 * 保证“检索范围 / 会话归属 / URL”三者不会互相矛盾。
 *
 * SSE 事件协议（F8 直接复用）：
 *   event: citations  data: {"sessionId":..,"grounded":..,"citations":[..]}
 *   event: delta      data: <增量文本>
 *   event: done       data: {"sessionId":..,"messageId":..,"answer":"<清理后全文>","grounded":..,"model":".."}
 *   event: error      data: {"message":".."}
 *
 * 所有可能失败的校验（问题为空、库不存在、会话跨库、检索异常）都在 prepare 里同步完成，
 * 因此流开始前仍能返回真实的 HTTP 错误码；流内只承担“模型生成/落库”失败。
 */
@RestController
@RequestMapping("/api/knowledge-bases/{kbId}/chat")
public class RagChatController {

    private final RagChatService ragChatService;
    private final TaskExecutor llmStreamExecutor;
    private final LlmProperties llmProperties;

    public RagChatController(RagChatService ragChatService,
                             @Qualifier(AsyncConfig.LLM_STREAM_EXECUTOR) TaskExecutor llmStreamExecutor,
                             LlmProperties llmProperties) {
        this.ragChatService = ragChatService;
        this.llmStreamExecutor = llmStreamExecutor;
        this.llmProperties = llmProperties;
    }

    @PostMapping
    public RagChatResponse chat(@CurrentUser AuthUser user,
                                @PathVariable Long kbId,
                                @RequestBody RagChatRequest request) {
        return ragChatService.chat(ragChatService.prepare(kbId, request, user.id()));
    }

    @PostMapping(value = "/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter stream(@CurrentUser AuthUser user,
                             @PathVariable Long kbId,
                             @RequestBody RagChatRequest request,
                             HttpServletResponse response) {
        RagChatPreparation preparation = ragChatService.prepare(kbId, request, user.id());
        SseEvents.requireUtf8(response);
        SseEmitter emitter = new SseEmitter(llmProperties.timeoutMs() + 5000);
        try {
            llmStreamExecutor.execute(() -> stream(preparation, emitter));
        }
        catch (RejectedExecutionException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "问答并发已满，请稍后重试");
        }
        return emitter;
    }

    /**
     * 异步线程内：先发出处，再逐段发正文，最后发清理后的完整回答。
     * 落库发生在 streamAnswer 返回前，所以 done 里的 messageId 一定是数据库已有的记录。
     */
    private void stream(RagChatPreparation preparation, SseEmitter emitter) {
        try {
            SseEvents.send(emitter, "citations", citationsPayload(preparation));
            RagChatResponse response = ragChatService.streamAnswer(
                    preparation, delta -> SseEvents.send(emitter, "delta", delta));
            SseEvents.send(emitter, "done", donePayload(response));
        }
        catch (Exception e) {
            String message = e instanceof ChatException
                    ? e.getMessage() : "问答生成失败：" + e.getMessage();
            SseEvents.trySend(emitter, "error", Map.of("message", message));
            emitter.complete();
            return;
        }
        emitter.complete();
    }

    private static Map<String, Object> citationsPayload(RagChatPreparation preparation) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", preparation.sessionId());
        payload.put("grounded", preparation.grounded());
        payload.put("citations", preparation.citations());
        // 首个事件就告诉前端是不是缓存命中，避免正文回来才闪一下徽标
        payload.put("cached", preparation.cachedAnswer() != null);
        return payload;
    }

    private static Map<String, Object> donePayload(RagChatResponse response) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", response.sessionId());
        payload.put("messageId", response.assistantMessageId());
        payload.put("answer", response.answer());
        payload.put("grounded", response.grounded());
        payload.put("model", response.model());
        payload.put("modelProfileId", response.modelProfileId());
        payload.put("modelProfileName", response.modelProfileName());
        payload.put("cached", response.cached());
        return payload;
    }
}
