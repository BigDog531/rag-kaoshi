package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.ChatModel;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.web.dto.ChatRequestDto;
import com.kaoyan.ragqa.web.dto.ChatResponseDto;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

    public LlmController(ChatModel chatModel,
                         @Qualifier(AsyncConfig.LLM_STREAM_EXECUTOR) TaskExecutor llmStreamExecutor,
                         LlmProperties properties) {
        this.chatModel = chatModel;
        this.llmStreamExecutor = llmStreamExecutor;
        this.properties = properties;
    }

    @PostMapping("/chat")
    public ChatResponseDto chat(@RequestBody ChatRequestDto request) {
        ChatResult result = chatModel.chat(toChatRequest(request));
        return new ChatResponseDto(result.content(), result.model(), result.streamed());
    }

    @PostMapping(value = "/chat/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter chatStream(@RequestBody ChatRequestDto request, HttpServletResponse response) {
        ChatRequest chatRequest = toChatRequest(request);
        // 不显式设置的话，容器默认按 ISO-8859-1 写响应，中文会变成“???”或乱码
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        SseEmitter emitter = new SseEmitter(properties.timeoutMs());
        try {
            llmStreamExecutor.execute(() -> {
                try {
                    ChatResult result = chatModel.chatStream(chatRequest,
                            delta -> send(emitter, "delta", delta));
                    send(emitter, "done", Map.of("model", result.model(), "content", result.content()));
                    emitter.complete();
                }
                catch (Exception e) {
                    String message = e instanceof ChatException
                            ? e.getMessage() : "大模型调用失败：" + e.getMessage();
                    trySend(emitter, "error", Map.of("message", message));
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

    /**
     * 显式指定 UTF-8：SSE 的默认字符集会让中文变成乱码（实测 MockMvc 与浏览器都会）。
     * 文本增量用 text/plain，结构化事件（done/error）用 JSON。
     */
    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event().name(event);
            if (data instanceof String text) {
                builder.data(text, MediaType.valueOf("text/plain;charset=UTF-8"));
            }
            else {
                builder.data(data, MediaType.APPLICATION_JSON);
            }
            emitter.send(builder);
        }
        catch (IOException e) {
            throw new IllegalStateException("SSE 发送失败（客户端可能已断开）", e);
        }
    }

    /** 出错时客户端可能已断开，这里再失败也只能放弃，避免把异常吞进日志以外的地方。 */
    private static void trySend(SseEmitter emitter, String event, Object data) {
        try {
            send(emitter, event, data);
        }
        catch (IllegalStateException ignored) {
            // 客户端断开属于正常终止，不重复抛给容器
        }
    }
}
