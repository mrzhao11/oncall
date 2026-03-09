package org.example.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.service.VectorSearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 内部文档查询工具
 * 使用 RAG (Retrieval-Augmented Generation) 从内部知识库检索相关文档
 */
@Component
public class InternalDocsTools {

    private static final Logger logger = LoggerFactory.getLogger(InternalDocsTools.class);

    /** 工具名常量，用于动态构建提示词 */
    public static final String TOOL_QUERY_INTERNAL_DOCS = "queryInternalDocs";

    private final VectorSearchService vectorSearchService;

    @Value("${rag.top-k:3}")
    private int topK = 3; // 默认值

    @Value("${tools.retry.max-attempts:3}")
    private int maxRetryAttempts;

    @Value("${tools.retry.backoff-ms:300}")
    private long retryBackoffMs;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 构造函数注入依赖
     * Spring 会自动注入 VectorSearchService
     */
    @Autowired
    public InternalDocsTools(VectorSearchService vectorSearchService) {
        this.vectorSearchService = vectorSearchService;
    }

    /**
     * 查询内部文档工具
     *
     * @param query 搜索查询，描述您要查找的信息
     * @return JSON 格式的搜索结果，包含相关文档内容、相似度分数和元数据
     */
    @Tool(description = "Use this tool to search internal documentation and knowledge base for relevant information. " +
            "It performs RAG (Retrieval-Augmented Generation) to find similar documents and extract processing steps. " +
            "This is useful when you need to understand internal procedures, best practices, or step-by-step guides " +
            "stored in the company's documentation.")
    public String queryInternalDocs(
            @ToolParam(description = "Search query describing what information you are looking for")
            String query) {
        if (query == null || query.isBlank()) {
            return ToolResponseHelper.buildError(
                    objectMapper,
                    ToolResponseHelper.ERROR_INVALID_ARGUMENT,
                    "query cannot be empty",
                    false,
                    1,
                    1,
                    Map.of("tool", TOOL_QUERY_INTERNAL_DOCS)
            );
        }

        int maxAttempts = Math.max(1, maxRetryAttempts);
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                // 使用向量搜索服务检索相关文档
                List<VectorSearchService.SearchResult> searchResults =
                        vectorSearchService.searchSimilarDocuments(query, topK);

                if (searchResults.isEmpty()) {
                    return ToolResponseHelper.buildNoResult(objectMapper,
                            "No relevant documents found in the knowledge base.");
                }

                // 将搜索结果转换为 JSON 格式
                return objectMapper.writeValueAsString(searchResults);
            } catch (Exception e) {
                String errorType = classifyErrorType(e);
                boolean retryable = isRetryable(errorType);

                if (retryable && attempt < maxAttempts) {
                    logger.warn("[工具警告] queryInternalDocs 第 {}/{} 次失败，准备重试: {}",
                            attempt, maxAttempts, e.getMessage());
                    sleepBeforeRetry(attempt);
                    continue;
                }

                logger.error("[工具错误] queryInternalDocs 执行失败", e);
                return ToolResponseHelper.buildError(
                        objectMapper,
                        errorType,
                        "Failed to query internal docs: " + e.getMessage(),
                        retryable,
                        attempt,
                        maxAttempts,
                        Map.of("tool", TOOL_QUERY_INTERNAL_DOCS, "query", query)
                );
            }
        }

        return ToolResponseHelper.buildError(
                objectMapper,
                ToolResponseHelper.ERROR_INTERNAL,
                "queryInternalDocs failed with unknown reason",
                false,
                1,
                Math.max(1, maxRetryAttempts)
        );
    }

    private String classifyErrorType(Exception e) {
        String message = e.getMessage();
        if (message == null) {
            return ToolResponseHelper.ERROR_INTERNAL;
        }
        String lower = message.toLowerCase();
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return ToolResponseHelper.ERROR_TIMEOUT;
        }
        if (lower.contains("connection") || lower.contains("refused")
                || lower.contains("unavailable") || lower.contains("network")) {
            return ToolResponseHelper.ERROR_UPSTREAM_UNAVAILABLE;
        }
        return ToolResponseHelper.ERROR_INTERNAL;
    }

    private boolean isRetryable(String errorType) {
        return ToolResponseHelper.ERROR_TIMEOUT.equals(errorType)
                || ToolResponseHelper.ERROR_UPSTREAM_UNAVAILABLE.equals(errorType);
    }

    private void sleepBeforeRetry(int attempt) {
        long backoff = Math.max(0L, retryBackoffMs) * attempt;
        if (backoff == 0L) {
            return;
        }
        try {
            Thread.sleep(backoff);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
