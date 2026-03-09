package org.example.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cosine similarity test using DashScope embedding model.
 * Uses application.yml configuration directly.
 */
@SpringBootTest(classes = EmbeddingSimilarityTest.TestConfig.class)
public class EmbeddingSimilarityTest {

    @Autowired
    private VectorEmbeddingService embeddingService;

    @Test
    void cosineSimilarityBetweenTwoTexts() {
        // 语义相似的告警querys，但其实几乎完全不同，仅仅是语义相似
        String textA = "磁盘使用率高导致服务不可用如何解决";
        String textB = "磁盘满导致服务不可用怎么处理";

        List<Float> vecA = embeddingService.generateEmbedding(textA);
        List<Float> vecB = embeddingService.generateEmbedding(textB);

        float similarity = embeddingService.calculateCosineSimilarity(vecA, vecB);
        System.out.println("Cosine similarity: " + similarity);

        assertTrue(similarity <= 1.0f && similarity >= -1.0f,
                "Cosine similarity should be within [-1, 1]");
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestConfig {
        @Bean
        VectorEmbeddingService vectorEmbeddingService() {
            return new VectorEmbeddingService();
        }
    }
}
