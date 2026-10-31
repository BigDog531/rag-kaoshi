package com.kaoyan.ragqa.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * SSE 发送工具：F6 的调试接口与 F7 的问答接口共用，避免两处 UTF-8 / 事件格式分叉。
 *
 * 关键点：
 *  1. 必须显式设置响应编码，否则容器默认 ISO-8859-1，中文会乱码；
 *  2. 文本增量用 text/plain;charset=UTF-8，结构化事件用 application/json；
 *  3. 发送失败（客户端断开）用 IllegalStateException 表达，由 trySend 静默吞掉。
 */
public final class SseEvents {

    private static final MediaType TEXT_UTF8 = MediaType.valueOf("text/plain;charset=UTF-8");

    private SseEvents() {
    }

    /** 在建 SseEmitter 之前调用；流式响应里的中文必须先固定为 UTF-8。 */
    public static void requireUtf8(HttpServletResponse response) {
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    }

    public static void send(SseEmitter emitter, String event, Object data) {
        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event().name(event);
            if (data instanceof String text) {
                builder.data(text, TEXT_UTF8);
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

    /** 出错时客户端可能已断开，这里再失败也只能放弃，属于正常终止。 */
    public static void trySend(SseEmitter emitter, String event, Object data) {
        try {
            send(emitter, event, data);
        }
        catch (IllegalStateException ignored) {
            // 客户端断开不重复抛给容器
        }
    }
}
