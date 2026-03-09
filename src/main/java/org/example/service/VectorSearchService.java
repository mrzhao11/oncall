package org.example.service;

import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.vector.request.*;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.request.data.EmbeddedText;
import io.milvus.v2.service.vector.response.SearchResp;
import io.milvus.v2.service.vector.request.ranker.RRFRanker;


import lombok.Getter;
import lombok.Setter;
import org.example.constant.MilvusConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 向量搜索服务
 * 负责从 Milvus 中搜索相似向量
 */
@Service
public class VectorSearchService {

    private static final Logger logger = LoggerFactory.getLogger(VectorSearchService.class);

    @Autowired
    private MilvusClientV2 milvusClient;

    @Autowired
    private VectorEmbeddingService embeddingService;

    /**
     * 搜索相似文档
     * 
     * @param query 查询文本
     * @param topK 返回最相似的K个结果
     * @return 搜索结果列表
     */
    public List<SearchResult> searchSimilarDocuments(String query, int topK) {

        try {
            logger.info("Hybrid 搜索开始: {}", query);

            // 1️⃣ dense 向量
            List<Float> denseVector = embeddingService.generateQueryVector(query);
            float[] denseArr = toFloatArray(denseVector);

            // 2️⃣ dense 搜索请求（top10）
            AnnSearchReq denseReq = AnnSearchReq.builder()
                    .vectorFieldName("vector")
                    .vectors(List.of(new FloatVec(denseArr)))
                    .topK(10)
                    .build();

            // 3️⃣ BM25 sparse 搜索请求（top10）
            AnnSearchReq sparseReq = AnnSearchReq.builder()
                    .vectorFieldName("sparse")
                    .vectors(List.of(new EmbeddedText(query)))   // ⭐关键词检索
                    .topK(10)
                    .build();

            // 4️⃣ Hybrid + RRF
            HybridSearchReq hybridReq = HybridSearchReq.builder()
                    .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .searchRequests(List.of(denseReq, sparseReq))
                    .ranker(RRFRanker.builder().k(60).build())
                    .topK(topK)
                    .outFields(List.of("id", "content", "metadata"))
                    .build();

            SearchResp resp = milvusClient.hybridSearch(hybridReq);

            return parseHybridResults(resp);

        } catch (Exception e) {
            logger.error("Hybrid 搜索失败", e);
            throw new RuntimeException(e);
        }
    }

    private List<SearchResult> parseHybridResults(SearchResp resp) {

        List<SearchResult> list = new ArrayList<>();

        if (resp.getSearchResults().isEmpty()) {
            return list;
        }

        var hits = resp.getSearchResults().get(0);

        for (var hit : hits) {

            SearchResult r = new SearchResult();

            r.setId(String.valueOf(hit.getId()));
            r.setScore(hit.getScore().floatValue());

            var entity = hit.getEntity();

            if (entity != null) {
                r.setContent(String.valueOf(entity.get("content")));
                Object meta = entity.get("metadata");
                if (meta != null) r.setMetadata(meta.toString());
            }

            list.add(r);
        }

        return list;
    }


    private float[] toFloatArray(List<Float> list) {
        float[] arr = new float[list.size()];
        for (int i = 0; i < list.size(); i++) arr[i] = list.get(i);
        return arr;
    }


    /**
     * 搜索结果类
     */
    @Setter
    @Getter
    public static class SearchResult {
        private String id; // 文档ID
        private String content; // 文档内容
        private float score; // 相似度分数
        private String metadata; // 其他元数据

    }
}
