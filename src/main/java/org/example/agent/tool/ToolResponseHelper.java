package org.example.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tool 响应构建器
 * 统一工具错误返回结构，便于 Agent 识别并执行重试/终止策略
 */
public final class ToolResponseHelper {

    public static final String ERROR_INVALID_ARGUMENT = "INVALID_ARGUMENT";
    public static final String ERROR_TIMEOUT = "TIMEOUT";
    public static final String ERROR_UPSTREAM_UNAVAILABLE = "UPSTREAM_UNAVAILABLE";
    public static final String ERROR_NOT_IMPLEMENTED = "NOT_IMPLEMENTED";
    public static final String ERROR_INTERNAL = "INTERNAL_ERROR";

    private ToolResponseHelper() {
    }

    public static String buildError(ObjectMapper objectMapper,
                                    String errorType,
                                    String message,
                                    boolean retryable,
                                    int attempt,
                                    int maxAttempts) {
        return buildError(objectMapper, errorType, message, retryable, attempt, maxAttempts, null);
    }

    public static String buildError(ObjectMapper objectMapper,
                                    String errorType,
                                    String message,
                                    boolean retryable,
                                    int attempt,
                                    int maxAttempts,
                                    Map<String, Object> details) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", false);
        payload.put("errorType", safeText(errorType, ERROR_INTERNAL));
        payload.put("message", safeText(message, "tool execution failed"));
        payload.put("retryable", retryable);
        payload.put("attempt", Math.max(1, attempt));
        payload.put("maxAttempts", Math.max(1, maxAttempts));
        payload.put("timestamp", Instant.now().toString());
        if (details != null && !details.isEmpty()) {
            payload.put("details", details);
        }
        return toJson(objectMapper, payload);
    }

    public static String buildNoResult(ObjectMapper objectMapper, String message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", true);
        payload.put("status", "no_results");
        payload.put("message", safeText(message, "no result"));
        payload.put("timestamp", Instant.now().toString());
        return toJson(objectMapper, payload);
    }

    private static String toJson(ObjectMapper objectMapper, Object payload) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload);
        } catch (Exception e) {
            return "{\"success\":false,\"errorType\":\"INTERNAL_ERROR\",\"message\":\"failed to serialize tool response\",\"retryable\":false}";
        }
    }

    private static String safeText(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
