package org.example.service;

//import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.MutationResult;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.vector.request.InsertReq;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.collection.request.LoadCollectionReq;

import lombok.Getter;
import lombok.Setter;
import org.example.constant.MilvusConstants;
import org.example.dto.DocumentChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 向量索引服务
 * 负责读取文件、生成向量、存储到 Milvus
 */
@Service
public class VectorIndexService {

    private static final Logger logger = LoggerFactory.getLogger(VectorIndexService.class);

    @Autowired
    private MilvusClientV2 milvusClient; // Milvus 客户端

    @Autowired
    private VectorEmbeddingService embeddingService; // 向量生成服务

    @Autowired
    private DocumentChunkService chunkService; // 文档分片服务

    @Value("${file.upload.path}")
    private String uploadPath; // 上传目录路径

    /**
     * 索引目录下的所有文件
     *
     * @param directoryPath 目录路径（可选，默认使用配置的上传目录）
     * @return 索引结果  这里可以优化：定时重建目录下所有文件的索引
     */
    // 使用指定目录或默认上传目录，遍历目录下所有支持的文件，逐个索引indexSingleFile
    // 返回索引结果，包括成功和失败的文件列表，总耗时等信息
    public IndexingResult indexDirectory(String directoryPath) {
        IndexingResult result = new IndexingResult();
        result.setStartTime(LocalDateTime.now()); // 记录开始时间

        try {
            // 使用指定目录或默认上传目录
            // 如果 directoryPath 为空，则使用 uploadPath
            String targetPath = (directoryPath != null && !directoryPath.trim().isEmpty())
                    ? directoryPath : uploadPath;

            Path dirPath = Paths.get(targetPath).normalize(); // 规范化路径
            File directory = dirPath.toFile(); // 转换为 File 对象

            if (!directory.exists() || !directory.isDirectory()) {
                throw new IllegalArgumentException("目录不存在或不是有效目录: " + targetPath);
            }

            // 记录目录路径
            result.setDirectoryPath(directory.getAbsolutePath());

            // 获取所有支持的文件
            File[] files = directory.listFiles((dir, name) ->
                    name.endsWith(".txt") || name.endsWith(".md")
            );

            // 如果没有文件，直接返回
            if (files == null || files.length == 0) {
                logger.warn("目录中没有找到支持的文件: {}", targetPath);
                result.setTotalFiles(0);
                result.setSuccess(true);
                result.setEndTime(LocalDateTime.now());
                return result;
            }

            result.setTotalFiles(files.length);
            logger.info("开始索引目录: {}, 找到 {} 个文件", targetPath, files.length);

            // 遍历并索引每个文件
            for (File file : files) {
                try {
                    indexSingleFile(file.getAbsolutePath());
                    result.incrementSuccessCount();
                    logger.info("✓ 文件索引成功: {}", file.getName());
                } catch (Exception e) {
                    result.incrementFailCount();
                    result.addFailedFile(file.getAbsolutePath(), e.getMessage());
                    logger.error("✗ 文件索引失败: {}", file.getName(), e);
                }
            }

            result.setSuccess(result.getFailCount() == 0);
            result.setEndTime(LocalDateTime.now());

            logger.info("目录索引完成: 总数={}, 成功={}, 失败={}",
                    result.getTotalFiles(), result.getSuccessCount(), result.getFailCount());

            return result;

        } catch (Exception e) {
            logger.error("索引目录失败", e);
            result.setSuccess(false);
            result.setErrorMessage(e.getMessage());
            result.setEndTime(LocalDateTime.now());
            return result;
        }
    }

    /**
     * 索引单个文件
     *
     * @param filePath 文件路径
     * @throws Exception 索引失败时抛出异常
     */
    // 读取文件内容，删除旧数据（如有），分片，生成向量，构造元数据，插入 Milvus
    public void indexSingleFile(String filePath) throws Exception {
        Path path = Paths.get(filePath).normalize(); // 规范化路径
        File file = path.toFile(); // 转换为 File 对象

        // 检查文件是否存在
        if (!file.exists() || !file.isFile()) {
            throw new IllegalArgumentException("文件不存在: " + filePath);
        }

        logger.info("开始索引文件: {}", path);

        // 1. 读取文件内容
        String content = Files.readString(path); // 读取文件内容为字符串
        logger.info("读取文件: {}, 内容长度: {} 字符", path, content.length());

        // 2. 删除该文件的旧数据（如果存在），防止重复索引
        deleteExistingData(path.toString());

        // 3. 文档分片
        List<DocumentChunk> chunks = chunkService.chunkDocument(content, path.toString());
        logger.info("文档分片完成: {} -> {} 个分片", filePath, chunks.size());

        // 4. 为每个分片生成向量并插入 Milvus
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk chunk = chunks.get(i);

            try {
                // 生成向量
                List<Float> vector = embeddingService.generateEmbedding(chunk.getContent());

                // 构建元数据（包含文件信息）
                Map<String, Object> metadata = buildMetadata(path.toString(), chunk, chunks.size());

                // 插入到 Milvus
                insertToMilvus(chunk.getContent(), vector, metadata, chunk.getChunkIndex());

                logger.info("✓ 分片 {}/{} 索引成功", i + 1, chunks.size());

            } catch (Exception e) {
                logger.error("✗ 分片 {}/{} 索引失败", i + 1, chunks.size(), e);
                throw new RuntimeException("分片索引失败: " + e.getMessage(), e);
            }
        }

        logger.info("文件索引完成: {}, 共 {} 个分片", filePath, chunks.size());
    }

    /**
     * 删除文件的旧数据（根据 _source 即文件路径来删除）
     * @param filePath 文件路径
     */
    private void deleteExistingData(String filePath) {

        try {
            Path path = Paths.get(filePath).normalize();
            String normalizedPath = path.toString().replace(File.separator, "/");

            String expr = "metadata[\"_source\"] == \"" + normalizedPath + "\"";

            milvusClient.delete(
                    DeleteReq.builder()
                            .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                            .filter(expr)
                            .build()
            );

            logger.info("✓ 删除旧数据完成: {}", normalizedPath);

        } catch (Exception e) {
            logger.warn("删除旧数据失败（可能首次索引）: {}", e.getMessage());
        }
    }


    /**
     * 构建元数据（包含文件信息）
     */
    // 包括 _source（文件路径）、_extension（文件扩展名）、_file_name（文件名）、chunkIndex、totalChunks、title（如有）
    private Map<String, Object> buildMetadata(String filePath, DocumentChunk chunk, int totalChunks) {
        Map<String, Object> metadata = new HashMap<>();

        // 标准化路径：使用统一的路径分隔符（正斜杠）用于存储，确保跨平台一致性
        Path path = Paths.get(filePath).normalize();
        String normalizedPath = path.toString().replace(File.separator, "/");

        // 文件信息
        Path fileName = path.getFileName(); // 获取文件名
        String fileNameStr = fileName != null ? fileName.toString() : "";
        String extension = ""; // 文件扩展名
        int dotIndex = fileNameStr.lastIndexOf('.');
        if (dotIndex > 0) {
            extension = fileNameStr.substring(dotIndex);
        }

        metadata.put("_source", normalizedPath); // 文件路径
        metadata.put("_extension", extension); // 文件扩展名
        metadata.put("_file_name", fileNameStr); // 文件名

        // 分片信息
        metadata.put("chunkIndex", chunk.getChunkIndex()); // 当前分片索引
        metadata.put("totalChunks", totalChunks); // 总分片数

        // 标题信息
        if (chunk.getTitle() != null && !chunk.getTitle().isEmpty()) {
            metadata.put("title", chunk.getTitle());
        }

        return metadata;
    }

    /**
     * 插入向量到 Milvus
     * @param content 文本内容
     * @param vector 向量
     * @param metadata 元数据
     * @param chunkIndex 分片索引
     */
    private void insertToMilvus(String content,
                                List<Float> vector,
                                Map<String, Object> metadata,
                                int chunkIndex) throws Exception {

        try {

            // load（v2）
            milvusClient.loadCollection(
                    LoadCollectionReq.builder()
                            .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                            .build()
            );

            String source = (String) metadata.get("_source");
            String id = UUID.nameUUIDFromBytes((source + "_" + chunkIndex).getBytes()).toString();

            com.google.gson.Gson gson = new com.google.gson.Gson();

            com.google.gson.JsonObject row = new com.google.gson.JsonObject();

            row.addProperty("id", id);
            row.addProperty("content", content);
            row.add("vector", gson.toJsonTree(vector));
            row.addProperty("metadata", gson.toJson(metadata));

            InsertReq req = InsertReq.builder()
                    .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .data(List.of(row))
                    .build();

            milvusClient.insert(req);

            logger.debug("向量插入成功: {}", id);

        } catch (Exception e) {
            logger.error("插入向量失败", e);
            throw e;
        }
    }


    /**
     * 索引结果类
     */
    @Getter
    public static class IndexingResult {
        @Setter
        private boolean success; // 总体是否成功
        @Setter
        private String directoryPath; // 索引的目录路径
        @Setter
        private int totalFiles; // 总文件数
        private int successCount; // 成功索引文件数
        private int failCount; // 失败索引文件数
        @Setter
        private LocalDateTime startTime;
        @Setter
        private LocalDateTime endTime;
        @Setter
        private String errorMessage;
        private Map<String, String> failedFiles = new HashMap<>();

        // 递增成功计数
        public void incrementSuccessCount() {
            this.successCount++;
        }

        // 递增失败计数
        public void incrementFailCount() {
            this.failCount++;
        }

        // 获取持续时间（毫秒）
        public long getDurationMs() {
            if (startTime != null && endTime != null) {
                return java.time.Duration.between(startTime, endTime).toMillis();
            }
            return 0;
        }

        // 添加失败文件及错误信息
        public void addFailedFile(String filePath, String error) {
            this.failedFiles.put(filePath, error);
        }
    }
}
