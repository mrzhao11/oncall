package org.example.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Retriever 离线评测 Runner（不实现 rerank，仅评测召回/排序质量）
 *
 * 输入：JSONL，每行一个样本
 * {
 *   "qid":"cpu-01",
 *   "question":"...",
 *   "gold":[{"source":"uploads/cpu_high_usage.md","chunkIndex":3}, ...],
 *   "note":"optional"
 * }
 *
 * 输出：
 * - eval_result.csv：逐条指标 + topK 返回 key 列表
 * - 控制台 summary：Hit@K/Recall@K/MRR@K/nDCG@K 均值 + 错误归因统计
 *
 * 运行方式（任选其一）：
 * 1) IDE 直接 Run main()
 * 2) mvn -DskipTests spring-boot:run -Dspring-boot.run.mainClass=org.example.service.EvalRunner
 *    并传参：--eval.file=eval_questions_gold.jsonl --eval.maxK=50 --eval.ks=1,3,5,10,20,50
 */
@SpringBootApplication(scanBasePackages = "org.example")
public class EvalRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    @Autowired
    private VectorSearchService vectorSearchService;

    @Autowired
    private Environment env;

    private  static final ObjectMapper om = new ObjectMapper();

    // ====== Entry ======
    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(EvalRunner.class);
        app.setWebApplicationType(WebApplicationType.NONE); // 不启动 web server
        ConfigurableApplicationContext ctx = app.run(args);
        SpringApplication.exit(ctx, () -> 0);
    }

    @Override
    public void run(String... args) throws Exception {
        String evalFile = get("eval.file", "eval_questions.jsonl");
        int maxK = Integer.parseInt(get("eval.maxK", "50"));
        String ksStr = get("eval.ks", "1,3,5,10,20,50");
        int targetK = Integer.parseInt(get("eval.targetK", "5"));
        String outCsv = get("eval.out", "eval_result.csv");

        int[] ks = parseKs(ksStr);

        List<EvalSample> samples = loadJsonl(evalFile);
        if (samples.isEmpty()) {
            log.error("No samples loaded from {}", evalFile);
            return;
        }

        // 统计每个 K 的 metrics 列表
        Map<Integer, List<Metrics>> perK = new LinkedHashMap<>();
        for (int k : ks) perK.put(k, new ArrayList<>());

        // 错误归因统计（基于 targetK 与 maxK）
        int notRecalled = 0;          // gold 不在 top maxK
        int recalledButLowRank = 0;   // 在 top maxK，但不在 top targetK
        int good = 0;                 // 在 top targetK

        Path outPath = Paths.get(outCsv);
        try (BufferedWriter w = Files.newBufferedWriter(outPath)) {
            w.write("qid,question,k,hit,recall,mrr,ndcg,first_rank,gold_keys,top_keys\n");

            for (EvalSample s : samples) {
                if (s.question == null || s.question.isBlank()) continue;

                List<VectorSearchService.SearchResult> results =
                        vectorSearchService.searchSimilarDocuments(s.question, maxK);

                // 用 maxK 计算 first rank（用于错误归因）
                Metrics atMax = evalAtK(s, results, maxK);
                if (atMax.firstRank == -1) notRecalled++;
                else if (atMax.firstRank > targetK) recalledButLowRank++;
                else good++;

                // 对各个 K 输出指标
                for (int k : ks) {
                    Metrics m = evalAtK(s, results, k);
                    perK.get(k).add(m);

                    String goldKeys = s.gold == null ? "" :
                            s.gold.stream().map(g -> g.source + "#" + g.chunkIndex)
                                    .collect(Collectors.joining("|"));
                    String topKeys = results.stream().limit(k)
                            .map(EvalRunner::keyFromResult)
                            .collect(Collectors.joining("|"));

                    w.write(csv(s.qid) + "," + csv(s.question) + "," + k + ","
                            + fmt(m.hit) + "," + fmt(m.recall) + "," + fmt(m.mrr) + "," + fmt(m.ndcg) + ","
                            + m.firstRank + "," + csv(goldKeys) + "," + csv(topKeys) + "\n");
                }
            }
        }

        // ===== Summary =====
        log.info("===== Retrieval Eval Summary =====");
        log.info("file={}, samples={}, maxK={}, ks={}, targetK={}",
                evalFile, samples.size(), maxK, Arrays.toString(ks), targetK);

        for (int k : ks) {
            List<Metrics> ms = perK.get(k);
            log.info("K={} | Hit@K={} | Recall@K={} | MRR@K={} | nDCG@K={}",
                    k,
                    fmt(avg(ms, m -> m.hit)),
                    fmt(avg(ms, m -> m.recall)),
                    fmt(avg(ms, m -> m.mrr)),
                    fmt(avg(ms, m -> m.ndcg)));
        }

        log.info("----- Error Analysis (based on maxK={} and targetK={}) -----", maxK, targetK);
        log.info("NotRecalled (gold not in top{}): {}", maxK, notRecalled);
        log.info("RecalledButLowRank (in top{}, but rank>{}): {}", maxK, targetK, recalledButLowRank);
        log.info("Good (rank<= {}): {}", targetK, good);
        log.info("Wrote CSV: {}", outPath.toAbsolutePath());
    }

    // ====== Core eval ======

    private Metrics evalAtK(EvalSample s, List<VectorSearchService.SearchResult> results, int k) {
        Set<String> goldKeys = new HashSet<>();
        if (s.gold != null) {
            for (GoldRef g : s.gold) {
                if (g == null || g.source == null) continue;
                goldKeys.add(g.source + "#" + g.chunkIndex);
            }
        }

        List<String> topKeys = results.stream().limit(k)
                .map(EvalRunner::keyFromResult)
                .collect(Collectors.toList());

        List<Integer> rel = new ArrayList<>(topKeys.size());
        for (String key : topKeys) rel.add(goldKeys.contains(key) ? 1 : 0);

        Metrics m = new Metrics();
        m.hit = rel.stream().anyMatch(v -> v == 1) ? 1.0 : 0.0;

        long found = rel.stream().filter(v -> v == 1).count();
        m.recall = (s.gold == null || s.gold.isEmpty()) ? 0.0 : (double) found / (double) s.gold.size();

        m.firstRank = -1;
        for (int i = 0; i < rel.size(); i++) {
            if (rel.get(i) == 1) {
                m.firstRank = i + 1; // 1-based
                break;
            }
        }
        m.mrr = (m.firstRank == -1) ? 0.0 : 1.0 / (double) m.firstRank;

        m.ndcg = ndcg(rel);
        return m;
    }

    /**
     * nDCG@K for binary relevance.
     */
    private double ndcg(List<Integer> rel) {
        double dcg = 0.0;
        for (int i = 0; i < rel.size(); i++) {
            int r = rel.get(i);
            if (r == 0) continue;
            dcg += (double) r / (log2(i + 2)); // i=0 => log2(2)=1
        }
        List<Integer> ideal = new ArrayList<>(rel);
        ideal.sort(Comparator.reverseOrder());
        double idcg = 0.0;
        for (int i = 0; i < ideal.size(); i++) {
            int r = ideal.get(i);
            if (r == 0) continue;
            idcg += (double) r / (log2(i + 2));
        }
        return idcg == 0.0 ? 0.0 : dcg / idcg;
    }

    private double log2(double x) {
        return Math.log(x) / Math.log(2.0);
    }

    // ====== IO ======

    private List<EvalSample> loadJsonl(String path) throws Exception {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            log.error("Eval file not found: {}", p.toAbsolutePath());
            return Collections.emptyList();
        }
        List<EvalSample> list = new ArrayList<>();
        try (BufferedReader br = Files.newBufferedReader(p)) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                EvalSample s = om.readValue(line, EvalSample.class);
                list.add(s);
            }
        }
        return list;
    }

    // ====== Helpers ======

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseMetadata(Object metadataObj) {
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

    private static String keyFromResult(VectorSearchService.SearchResult r) {
        Map<String, Object> md = parseMetadata(r.getMetadata());
        String source = valueAsString(md, "_source", valueAsString(md, "source", "unknown"));
        int chunkIndex = valueAsInt(md, "chunkIndex",
                valueAsInt(md, "chunk_index",
                        valueAsInt(md, "chunk", -1)));
        return source + "#" + chunkIndex;
    }

    private static String valueAsString(Map<String, Object> md, String key, String def) {
        if (md == null) return def;
        Object v = md.get(key);
        return v == null ? def : String.valueOf(v);
    }

    private static int valueAsInt(Map<String, Object> md, String key, int def) {
        if (md == null) return def;
        Object v = md.get(key);
        if (v == null) return def;
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (Exception e) {
            return def;
        }
    }

    private static int[] parseKs(String ksStr) {
        String[] parts = ksStr.split(",");
        List<Integer> ks = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            ks.add(Integer.parseInt(t));
        }
        // 去重 + 排序
        return ks.stream().distinct().sorted().mapToInt(i -> i).toArray();
    }

    private String get(String key, String def) {
        String v = env.getProperty(key);
        return (v == null || v.isBlank()) ? def : v.trim();
    }

    private static double avg(List<Metrics> ms, Getter g) {
        if (ms == null || ms.isEmpty()) return 0.0;
        double sum = 0.0;
        for (Metrics m : ms) sum += g.get(m);
        return sum / (double) ms.size();
    }

    private static String fmt(double x) {
        return String.format(Locale.US, "%.3f", x);
    }

    private static String csv(String s) {
        if (s == null) return "\"\"";
        String t = s.replace("\"", "\"\"");
        return "\"" + t + "\"";
    }



    // ====== POJOs ======

    public static class GoldRef {
        public String source;
        public int chunkIndex;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class EvalSample {
        public String qid;
        public String question;
        public List<GoldRef> gold;
        public String note;
    }

    public static class Metrics {
        public double hit;
        public double recall;
        public double mrr;
        public double ndcg;
        public int firstRank;
    }

    private interface Getter {
        double get(Metrics m);
    }
}
