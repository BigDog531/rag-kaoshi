package com.kaoyan.ragqa.web.dto;

/** 会话重命名：去首尾空白后 1–100 字。 */
public record UpdateSessionRequest(String title) {
}
