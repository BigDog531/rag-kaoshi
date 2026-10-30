package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.llm.ChatException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * 异常处理：F2 只补两类可读错误（默认响应不会带上我们写的中文原因）。
 * F6 增加大模型失败的 502；完整的全局异常体系与统一返回体留给 F9。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Map.of("message", "文件过大，单文件上限 20MB"));
    }

    /** 把 ResponseStatusException 里的中文 reason 放进响应体，前端才能直接展示。 */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleResponseStatus(ResponseStatusException ex) {
        String message = ex.getReason() == null ? "请求失败" : ex.getReason();
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", message));
    }

    /** 大模型失败（Key 缺失、上游报错、流中断等）：502 表示“我们正常，外部依赖出错”。 */
    @ExceptionHandler(ChatException.class)
    public ResponseEntity<Map<String, String>> handleChat(ChatException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", ex.getMessage()));
    }
}
