package com.kaoyan.ragqa.web.dto;

public record LlmSettingsRequest(
        String provider,
        String baseUrl,
        String model,
        String apiKey) {
}
