package org.example.controller;

//import io.milvus.client.MilvusServiceClient;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.collection.request.ListCollectionsReq;
import io.milvus.v2.service.collection.response.ListCollectionsResp;


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * Milvus 测试控制器
 * 用于测试数据库连接和数据读取
 */
@RestController
@RequestMapping("/milvus")
public class MilvusCheckController {

    @Autowired
    private MilvusClientV2 milvusClient;

    /**
     * 简单的健康检查
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> simpleHealth() {

        Map<String, Object> result = new HashMap<>();

        try {

            // 测试列出集合以验证连接
            ListCollectionsResp resp = milvusClient.listCollections();

            result.put("message", "ok");
            result.put("collections", resp.getCollectionNames());

            return ResponseEntity.ok(result);

        } catch (Exception e) {
            result.put("error", e.getMessage());
            return ResponseEntity.status(503).body(result);
        }
    }

}
