package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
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

    private final LlmGateway llmGateway;
    private final TaskExecutor llmStreamExecutor;
    private final LlmProperties properties;
    private final LlmConfigResolver llmConfigResolver;

    public LlmController(LlmGateway llmGateway,
                         @Qualifier(AsyncConfig.LLM_STREAM_EXECUTOR) TaskExecutor llmStreamExecutor,
                         LlmProperties properties,
                         LlmConfigResolver llmConfigResolver) {
        this.llmGateway = llmGateway;
        this.llmStreamExecutor = llmStreamExecutor;
        this.properties = properties;
        this.llmConfigResolver = llmConfigResolver;
    }

    @PostMapping("/chat")
    public ChatResponseDto chat(@CurrentUser AuthUser user, @RequestBody ChatRequestDto request) {
        // 配置在请求线程解析；没配 Key 时直接 400，不进入调用
        ResolvedLlmConfig config = llmConfigResolver.resolve(user.id());
        ChatResult result = llmGateway.chat(debugContext(user), toChatRequest(request), config);
        return new ChatResponseDto(result.content(), result.model(), result.streamed());
    }

    @PostMapping(value = "/chat/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter chatStream(@CurrentUser AuthUser user,
                                 @RequestBody ChatRequestDto request,
                                 HttpServletResponse response) {
        ChatRequest chatRequest = toChatRequest(request);
        // 先解析配置：未配置时在 SSE 开始前返回真正的 400
        ResolvedLlmConfig config = llmConfigResolver.resolve(user.id());
        SseEvents.requireUtf8(response);
        SseEmitter emitter = new SseEmitter(properties.timeoutMs());
        try {
            llmStreamExecutor.execute(() -> {
                try {
                    ChatResult result = llmGateway.chatStream(debugContext(user), chatRequest, config,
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

    private static LlmCallContext debugContext(AuthUser user) {
        return new LlmCallContext(user.id(), null, null, LlmCallType.DEBUG);
    }

    private ChatRequest toChatRequest(ChatRequestDto request) {
        if (request == null || request.prompt() == null || request.prompt().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提示语不能为空");
        }
        return new ChatRequest(request.systemPrompt(), request.prompt(), request.temperature());
    }
}
