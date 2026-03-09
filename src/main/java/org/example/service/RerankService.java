package org.example.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.List;

/**
 * Cross-Encoder 重排服务（HTTP 调用外部 rerank 服务）
 */
@Service
public class RerankService {

    private static final Logger logger = LoggerFactory.getLogger(RerankService.class);

    @Value("${rag.rerank.enabled:false}")
    private boolean enabled;

    @Value("${rag.rerank.url:http://localhost:8000/rerank}")
    private String rerankUrl;

    @Value("${rag.rerank.timeout-ms:3000}")
    private int timeoutMs;

    private volatile RestTemplate restTemplate;

    public boolean isEnabled() {
        return enabled;
    }

    public List<Double> rerank(String query, List<String> documents) {
        if (!enabled) {
            return null;
        }
        if (documents == null || documents.isEmpty()) {
            return Collections.emptyList();
        }

        try {
            RerankRequest request = new RerankRequest(query, documents);
            RerankResponse response = getRestTemplate().postForObject(rerankUrl, request, RerankResponse.class);
            if (response == null || response.getScores() == null) {
                logger.warn("Rerank 返回为空，fallback 到原始排序");
                return null;
            }
            if (response.getScores().size() != documents.size()) {
                logger.warn("Rerank 返回条数不一致，expected={}, actual={}",
                        documents.size(), response.getScores().size());
                return null;
            }
            return response.getScores();
        } catch (Exception e) {
            logger.error("Rerank 调用失败，fallback 到原始排序", e);
            return null;
        }
    }

    private RestTemplate getRestTemplate() {
        if (restTemplate == null) {
            synchronized (this) {
                if (restTemplate == null) {
                    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                    factory.setConnectTimeout(timeoutMs);
                    factory.setReadTimeout(timeoutMs);
                    restTemplate = new RestTemplate(factory);
                }
            }
        }
        return restTemplate;
    }

    public static class RerankRequest {
        private String query;
        private List<String> documents;

        public RerankRequest() {
        }

        public RerankRequest(String query, List<String> documents) {
            this.query = query;
            this.documents = documents;
        }

        public String getQuery() {
            return query;
        }

        public void setQuery(String query) {
            this.query = query;
        }

        public List<String> getDocuments() {
            return documents;
        }

        public void setDocuments(List<String> documents) {
            this.documents = documents;
        }
    }

    public static class RerankResponse {
        private List<Double> scores;

        public List<Double> getScores() {
            return scores;
        }

        public void setScores(List<Double> scores) {
            this.scores = scores;
        }
    }
}
