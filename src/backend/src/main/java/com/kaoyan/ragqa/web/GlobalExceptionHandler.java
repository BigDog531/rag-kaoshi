package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.web.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

/**
 * 统一错误出口：所有异常都在这里转成 ApiErrorResponse，前端不用再猜 Spring 默认错误页。
 * 业务代码继续用 ResponseStatusException 抛中文原因，不需要为每种错误建自定义异常。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleMaxUploadSize(
            MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return error(HttpStatus.CONTENT_TOO_LARGE, "文件过大：普通文档上限 20MB，备份包上限 200MB", request);
    }

    /** 把 ResponseStatusException 里的中文 reason 放进响应体，前端才能直接展示。 */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatus(
            ResponseStatusException ex, HttpServletRequest request) {
        String message = ex.getReason() == null ? "请求失败" : ex.getReason();
        return error(ex.getStatusCode().value(), message, request);
    }

    /** 大模型失败（Key 缺失、上游报错、流中断等）：502 表示“我们正常，外部依赖出错”。 */
    @ExceptionHandler(ChatException.class)
    public ResponseEntity<ApiErrorResponse> handleChat(
            ChatException ex, HttpServletRequest request) {
        log.warn("大模型调用失败: {}", ex.getMessage());
        String message = ex.getMessage() == null ? "大模型调用失败" : ex.getMessage();
        return error(HttpStatus.BAD_GATEWAY, message, request);
    }

    /** 请求格式类问题统一 400，避免 Spring 默认体把内部类名漏给前端。 */
    @ExceptionHandler({
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(
            Exception ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "请求参数不合法", request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "请求方法不支持", request);
    }

    /**
     * 兜底：未预料到的异常记完整堆栈，但响应只给通用文案，不泄漏实现细节。
     * 若异常本身带状态码（如 415 不支持的 Content-Type），沿用它的状态码而不是一律 500。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(
            Exception ex, HttpServletRequest request) {
        if (ex instanceof ErrorResponse errorResponse) {
            int status = errorResponse.getStatusCode().value();
            return error(status, statusMessage(status), request);
        }
        log.error("未处理异常: {} {}", request.getMethod(), request.getRequestURI(), ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误", request);
    }

    private static ResponseEntity<ApiErrorResponse> error(
            HttpStatus status, String message, HttpServletRequest request) {
        return error(status.value(), message, request);
    }

    private static ResponseEntity<ApiErrorResponse> error(
            int status, String message, HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(ApiErrorResponse.of(status, message, request.getRequestURI()));
    }

    private static String statusMessage(int status) {
        return switch (status) {
            case 404 -> "接口不存在";
            case 405 -> "请求方法不支持";
            case 406 -> "不支持的响应格式";
            case 415 -> "不支持的请求格式";
            default -> "请求无法处理";
        };
    }
}
