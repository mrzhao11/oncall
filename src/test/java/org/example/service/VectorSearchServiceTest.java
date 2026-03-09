package org.example.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/**
 * 用于 RAG 检索离线评测的辅助测试：
 * - 读取 eval_questions.jsonl
 * - 对每条问题检索 topN（默认 10）
 * - 输出 candidates_for_labeling.jsonl（每行一题，含候选 chunk，便于人工标 gold）
 */
@SpringBootTest(classes = org.example.Main.class)
class VectorSearchServiceTest {

    @Autowired
    private VectorSearchService vectorSearchService;

    private final ObjectMapper om = new ObjectMapper();

    // ====== 输入：eval_questions.jsonl 的结构 ======
    public static class GoldRef {
        public String source;
        public int chunkIndex;
    }

    public static class EvalSample {
        public String qid;
        public String question;
        public List<GoldRef> gold;   // 允许为空
        public String doc_hint;      // 允许为空
    }

    // ====== 输出：候选结果结构（便于人工标注） ======
    public static class Candidate {
        public int rank;
        public double score;
        public String key;       // source#chunkIndex
        public String source;    // metadata._source
        public int chunkIndex;   // metadata.chunkIndex
        public String title;     // metadata.title / metadata._file_name
        public String excerpt;   // content 截断
    }

    public static class DumpLine {
        public String qid;
        public String question;
        public String doc_hint;
        public List<Candidate> candidates;
    }

    /**
     * 运行该测试后：
     * - 读取 src/test/resources/eval_questions.jsonl
     * - 输出 target/candidates_for_labeling.jsonl
     */
    @Test
    void dumpTop10CandidatesForAllQuestions() throws Exception {
        // 1) 输入文件：放在 src/main/resources/
        String inPath = "src/main/resources/eval_questions.jsonl";

        // 2) 输出文件：放在 src/main/resources/
        Path outPath = Paths.get("src/main/resources/candidates_for_labeling.jsonl");

        // 3) 参数：你可按需调大
        int topN = 10;
        int excerptMax = 900;

        List<EvalSample> samples = loadJsonl(inPath);

        // 若你希望输出更干净，也可以在开头先删掉旧文件
        Files.createDirectories(outPath.getParent());

        try (BufferedWriter bw = Files.newBufferedWriter(outPath)) {
            for (EvalSample s : samples) {

                List<VectorSearchService.SearchResult> results =
                        vectorSearchService.searchSimilarDocuments(s.question, topN);

                DumpLine line = new DumpLine();
                line.qid = s.qid;
                line.question = s.question;
                line.doc_hint = s.doc_hint;
                line.candidates = new ArrayList<>();

                for (int i = 0; i < results.size(); i++) {
                    VectorSearchService.SearchResult r = results.get(i);
                    Map<String, Object> md = parseMetadata(r.getMetadata());

                    String source = String.valueOf(md.getOrDefault("_source", "unknown"));
                    int chunkIndex = parseInt(md.getOrDefault("chunkIndex", -1), -1);

                    String title = "";
                    if (md.containsKey("title")) title = String.valueOf(md.get("title"));
                    else if (md.containsKey("_file_name")) title = String.valueOf(md.get("_file_name"));

                    String excerpt = r.getContent() == null ? "" : r.getContent().replace("\r", "");
                    if (excerpt.length() > excerptMax) excerpt = excerpt.substring(0, excerptMax) + "...";

                    Candidate c = new Candidate();
                    c.rank = i + 1;
                    c.score = r.getScore();
                    c.source = source;
                    c.chunkIndex = chunkIndex;
                    c.key = source + "#" + chunkIndex;
                    c.title = title;
                    c.excerpt = excerpt;

                    line.candidates.add(c);
                }

                bw.write(om.writeValueAsString(line));
                bw.newLine();
            }
        }

        System.out.println("Wrote candidates dump to: " + outPath.toAbsolutePath());
    }

    // ----------------- helpers -----------------

    private List<EvalSample> loadJsonl(String path) throws Exception {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            throw new IllegalStateException("eval_questions.jsonl not found: " + p.toAbsolutePath()
                    + "\n请把评测问题文件放到 src/test/resources/eval_questions.jsonl");
        }

        List<EvalSample> list = new ArrayList<>();
        try (BufferedReader br = Files.newBufferedReader(p)) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                list.add(om.readValue(line, EvalSample.class));
            }
        }
        return list;
    }

    private int parseInt(Object x, int def) {
        try { return Integer.parseInt(String.valueOf(x)); }
        catch (Exception e) { return def; }
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMetadata(Object metadataObj) {
        if (metadataObj == null) return Map.of();

        // 1) 如果本来就是 Map，直接用（兼容未来类型变化）
        if (metadataObj instanceof Map) {
            return (Map<String, Object>) metadataObj;
        }

        // 2) 如果是 String，尝试按 JSON 解析
        if (metadataObj instanceof String s) {
            s = s.trim();
            if (s.isEmpty()) return Map.of();
            try {
                return om.readValue(s, Map.class);
            } catch (Exception ignore) {
                // 不是 JSON，就当做没有 metadata
                return Map.of();
            }
        }

        // 3) 其他类型：兜底空
        return Map.of();
    }

}
