package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.ChatModel;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.ChatRequestDto;
import com.kaoyan.ragqa.web.dto.ChatResponseDto;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * 大模型调试接口：只证明“能稳定调模型”，不查资料、不拼 RAG Prompt（F7 再做）。
 * SSE 事件协议（F8 前端直接复用）：
 *   event: delta   data: <增量文本>
 *   event: done    data: {"model":"...","content":"<全文>"}
 *   event: error   data: {"message":"..."}
 */
@RestController
@RequestMapping("/api/llm")
public class LlmController {

    private final ChatModel chatModel;
    private final TaskExecutor llmStreamExecutor;
    private final LlmProperties properties;
    private final LlmConfigResolver llmConfigResolver;

    public LlmController(ChatModel chatModel,
                         @Qualifier(AsyncConfig.LLM_STREAM_EXECUTOR) TaskExecutor llmStreamExecutor,
                         LlmProperties properties,
                         LlmConfigResolver llmConfigResolver) {
        this.chatModel = chatModel;
        this.llmStreamExecutor = llmStreamExecutor;
        this.properties = properties;
        this.llmConfigResolver = llmConfigResolver;
    }

    @PostMapping("/chat")
    public ChatResponseDto chat(@CurrentUser AuthUser user, @RequestBody ChatRequestDto request) {
        // 配置在请求线程解析；没配 Key 时直接 400，不进入调用
        LlmConfig config = llmConfigResolver.resolve(user.id());
        ChatResult result = chatModel.chat(toChatRequest(request), config);
        return new ChatResponseDto(result.content(), result.model(), result.streamed());
    }

    @PostMapping(value = "/chat/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter chatStream(@CurrentUser AuthUser user,
                                 @RequestBody ChatRequestDto request,
                                 HttpServletResponse response) {
        ChatRequest chatRequest = toChatRequest(request);
        // 先解析配置：未配置时在 SSE 开始前返回真正的 400
        LlmConfig config = llmConfigResolver.resolve(user.id());
        SseEvents.requireUtf8(response);
        SseEmitter emitter = new SseEmitter(properties.timeoutMs());
        try {
            llmStreamExecutor.execute(() -> {
                try {
                    ChatResult result = chatModel.chatStream(chatRequest, config,
                            delta -> SseEvents.send(emitter, "delta", delta));
                    SseEvents.send(emitter, "done", Map.of("model", result.model(), "content", result.content()));
                    emitter.complete();
                }
                catch (Exception e) {
                    String message = e instanceof ChatException
                            ? e.getMessage() : "大模型调用失败：" + e.getMessage();
                    SseEvents.trySend(emitter, "error", Map.of("message", message));
                    emitter.complete();
                }
            });
        }
        catch (RejectedExecutionException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "大模型并发已满，请稍后重试");
        }
        return emitter;
    }

    private ChatRequest toChatRequest(ChatRequestDto request) {
        if (request == null || request.prompt() == null || request.prompt().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提示语不能为空");
        }
        return new ChatRequest(request.systemPrompt(), request.prompt(), request.temperature());
    }
}
