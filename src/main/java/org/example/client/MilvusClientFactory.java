package org.example.client;

import io.milvus.client.MilvusServiceClient;
import io.milvus.common.clientenum.FunctionType;
import io.milvus.v2.common.DataType;
import io.milvus.param.ConnectParam;
import io.milvus.param.IndexType;
import io.milvus.param.MetricType;
import io.milvus.param.R;
import io.milvus.param.RpcStatus;
import io.milvus.param.collection.*;
import io.milvus.param.index.CreateIndexParam;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.AddFieldReq;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.collection.request.LoadCollectionReq;
import org.example.config.MilvusProperties;
import org.example.constant.MilvusConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.client.ConnectConfig;


import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Milvus 客户端工厂类
 * 负责创建和初始化 Milvus 客户端连接
 */
@Component
public class MilvusClientFactory {

    @Autowired
    private MilvusProperties milvusProperties;

    public MilvusClientV2 createClient() {

        ConnectConfig config = ConnectConfig.builder()
                .uri("http://" + milvusProperties.getHost() + ":" + milvusProperties.getPort())
                .build();

        MilvusClientV2 client = new MilvusClientV2(config);

        createCollectionIfNeeded(client);

        return client;
    }

    private void createCollectionIfNeeded(MilvusClientV2 client) {

        boolean exists = client.hasCollection(
                HasCollectionReq.builder()
                        .collectionName("biz") // 使用相同的 collection 名称
                        .build()
        );

        if (exists) return;

        CreateCollectionReq.CollectionSchema schema = client.createSchema();

        schema.addField(AddFieldReq.builder()
                .fieldName("id")
                .dataType(DataType.VarChar)
                .isPrimaryKey(true)
                .maxLength(64)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName("content")
                .dataType(DataType.VarChar)
                .maxLength(8192)
                .enableAnalyzer(true)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName("vector")
                .dataType(DataType.FloatVector)
                .dimension(1536)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName("sparse")
                .dataType(DataType.SparseFloatVector)
                .build());

        // ⭐ BM25
        schema.addFunction(CreateCollectionReq.Function.builder()
                .name("bm25_fn")
                .functionType(FunctionType.BM25)
                .inputFieldNames(List.of("content"))
                .outputFieldNames(List.of("sparse"))
                .build());

        List<IndexParam> indexes = List.of(

                IndexParam.builder()
                        .fieldName("vector")
                        .indexType(IndexParam.IndexType.AUTOINDEX)
                        .metricType(IndexParam.MetricType.COSINE)
                        .build(),

                IndexParam.builder()
                        .fieldName("sparse")
                        .indexType(IndexParam.IndexType.SPARSE_INVERTED_INDEX)
                        .metricType(IndexParam.MetricType.BM25)
                        .build()
        );

        client.createCollection(
                CreateCollectionReq.builder()
                        .collectionName("biz")
                        .collectionSchema(schema)
                        .indexParams(indexes)
                        .build()
        );

        client.loadCollection(
                LoadCollectionReq.builder()
                        .collectionName("biz")
                        .build()
        );
    }
}

//@Component
//public class MilvusClientFactory {
//
//    private static final Logger logger = LoggerFactory.getLogger(MilvusClientFactory.class);
//
//    @Autowired
//    private MilvusProperties milvusProperties;
//
//    public MilvusClientV2 createClient() {
//
//        ConnectConfig config = ConnectConfig.builder()
//                .uri("http://" + milvusProperties.getHost() + ":" + milvusProperties.getPort())
//                .build();
//
//        return new MilvusClientV2(config);
//    }
//
//    /**
//     * 创建并初始化 Milvus 客户端
//     *
//     * 简化版本：直接连接并创建 collection
//     *
//     * @return MilvusServiceClient 实例
//     * @throws RuntimeException 如果连接或初始化失败
//     */
////    public MilvusServiceClient createClient() {
////        MilvusServiceClient client = null;
////
////        try {
////            // 1. 连接到 Milvus
////            logger.info("正在连接到 Milvus: {}:{}", milvusProperties.getHost(), milvusProperties.getPort());
////            client = connectToMilvus();
////            logger.info("成功连接到 Milvus");
////
////            // 2. 检查并创建 biz collection（如果不存在）
////            if (!collectionExists(client, MilvusConstants.MILVUS_COLLECTION_NAME)) {
////                logger.info("collection '{}' 不存在，正在创建...", MilvusConstants.MILVUS_COLLECTION_NAME);
////                createBizCollection(client);
////                logger.info("成功创建 collection '{}'", MilvusConstants.MILVUS_COLLECTION_NAME);
////
////                // 创建索引
////                createIndexes(client);
////                logger.info("成功创建索引");
////            } else {
////                logger.info("collection '{}' 已存在", MilvusConstants.MILVUS_COLLECTION_NAME);
////            }
////
////            return client;
////
////        } catch (Exception e) {
////            logger.error("创建 Milvus 客户端失败", e);
////            if (client != null) {
////                client.close();
////            }
////            throw new RuntimeException("创建 Milvus 客户端失败: " + e.getMessage(), e);
////        }
////    }
//
//    /**
//     * 连接到 Milvus
//     */
//    private MilvusServiceClient connectToMilvus() {
//        ConnectParam.Builder builder = ConnectParam.newBuilder()
//                .withHost(milvusProperties.getHost())
//                .withPort(milvusProperties.getPort())
//                .withConnectTimeout(milvusProperties.getTimeout(), TimeUnit.MILLISECONDS);
//
//        // 如果配置了用户名和密码
//        if (milvusProperties.getUsername() != null && !milvusProperties.getUsername().isEmpty()) {
//            builder.withAuthorization(milvusProperties.getUsername(), milvusProperties.getPassword());
//        }
//
//        return new MilvusServiceClient(builder.build());
//    }
//
//    /**
//     * 检查 collection 是否存在
//     */
//    private boolean collectionExists(MilvusServiceClient client, String collectionName) {
//        R<Boolean> response = client.hasCollection(HasCollectionParam.newBuilder()
//                .withCollectionName(collectionName)
//                .build());
//
//        if (response.getStatus() != 0) {
//            throw new RuntimeException("检查 collection 失败: " + response.getMessage());
//        }
//
//        return response.getData();
//    }
//
//    /**
//     * 创建 biz collection
//     */
//    private void createBizCollection(MilvusServiceClient client) {
//        // 定义字段
//        FieldType idField = FieldType.newBuilder()
//                .withName("id")
//                .withDataType(DataType.VarChar)
//                .withMaxLength(MilvusConstants.ID_MAX_LENGTH)
//                .withPrimaryKey(true)
//                .build();
//
//        FieldType vectorField = FieldType.newBuilder()
//                .withName("vector")
//                .withDataType(DataType.FloatVector)  // 改为 FloatVector
//                .withDimension(MilvusConstants.VECTOR_DIM)
//                .build();
//
//        FieldType contentField = FieldType.newBuilder()
//                .withName("content")
//                .withDataType(DataType.VarChar)
//                .withMaxLength(MilvusConstants.CONTENT_MAX_LENGTH)
//                .build();
//
//        FieldType metadataField = FieldType.newBuilder()
//                .withName("metadata")
//                .withDataType(DataType.JSON)
//                .build();
//
//        // 创建 collection schema
//        CollectionSchemaParam schema = CollectionSchemaParam.newBuilder()
//                .withEnableDynamicField(false)
//                .addFieldType(idField)
//                .addFieldType(vectorField)
//                .addFieldType(contentField)
//                .addFieldType(metadataField)
//                .build();
//
//        // 创建 collection
//        CreateCollectionParam createParam = CreateCollectionParam.newBuilder()
//                .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
//                .withDescription("Business knowledge collection")
//                .withSchema(schema)
//                .withShardsNum(MilvusConstants.DEFAULT_SHARD_NUMBER)
//                .build();
//
//        R<RpcStatus> response = client.createCollection(createParam);
//        if (response.getStatus() != 0) {
//            throw new RuntimeException("创建 collection 失败: " + response.getMessage());
//        }
//    }
//
//    /**
//     * 为 collection 创建索引
//     */
//    private void createIndexes(MilvusServiceClient client) {
//        // 为 vector 字段创建索引（FloatVector 使用 IVF_FLAT 和 L2 距离）
//        CreateIndexParam vectorIndexParam = CreateIndexParam.newBuilder()
//                .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
//                .withFieldName("vector")
//                .withIndexType(IndexType.IVF_FLAT)
//                .withMetricType(MetricType.L2)  // L2 距离（欧氏距离）
//                .withExtraParam("{\"nlist\":128}")
//                .withSyncMode(Boolean.FALSE)
//                .build();
//
//        R<RpcStatus> response = client.createIndex(vectorIndexParam);
//        if (response.getStatus() != 0) {
//            throw new RuntimeException("创建 vector 索引失败: " + response.getMessage());
//        }
//
//        logger.info("成功为 vector 字段创建索引");
//    }
//}
