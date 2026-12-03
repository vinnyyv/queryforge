package io.github.vinnyyv.queryforge.rag;

import io.github.vinnyyv.queryforge.config.AgentProperties;
import io.github.vinnyyv.queryforge.rag.SchemaModel.SchemaDoc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hybrid schema retrieval: dense vectors (semantic) and lexical (literal) recall, fused with RRF.
 * <p>
 * Dense vectors alone are unstable for literal entities and column names such as "alipay" or "gmt_create"
 * (nearby meanings drift), and lexical matching alone misses semantic equivalents. The two complement each other:
 * <ul>
 *   <li>Dense: {@link RedisVectorStore} KNN over Gemini embeddings.</li>
 *   <li>Lexical: an in-memory inverted index that splits text into <b>ASCII tokens plus CJK character bigrams</b>
 *       (no word segmenter needed), scored by IDF-weighted sums so rare literal hits score high.</li>
 *   <li>Fusion: Reciprocal Rank Fusion, score = sum of 1/(k+rank), k=60. It uses ranks only, never the incompatible raw scores.</li>
 * </ul>
 * The corpus is the schema catalog, fixed at startup (hundreds of documents), so scanning it in memory is cheap.
 */
@Component
public class HybridSchemaRetriever {

    private static final Logger log = LoggerFactory.getLogger(HybridSchemaRetriever.class);
    private static final int RRF_K = 60;

    private final RedisVectorStore vectorStore;
    private final AgentProperties props;
    private final int perTableCap;

    /** Corpus: id → document */
    private final Map<String, SchemaDoc> corpus = new LinkedHashMap<>();
    /** Intermediate state of the lexical inverted index: the set of terms of each document */
    private final Map<String, Set<String>> docTerms = new HashMap<>();
    /** term → document frequency, used for IDF */
    private final Map<String, Integer> df = new HashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public HybridSchemaRetriever(ObjectProvider<RedisVectorStore> vectorStoreProvider, AgentProperties props,
                                 SchemaCatalog catalog) {
        this.vectorStore = vectorStoreProvider.getIfAvailable();
        this.props = props;
        // Auto-learned catalogs have one document per column, so a wide table can crowd out every other table.
        // Cap documents per table there to keep results diverse; the curated catalog keeps its original ranking.
        this.perTableCap = "introspected".equals(catalog.source()) ? 2 : Integer.MAX_VALUE;
        for (SchemaDoc d : catalog.documents()) {
            corpus.put(d.id(), d);
            Set<String> terms = tokenize(d.text());
            docTerms.put(d.id(), terms);
            for (String t : terms) {
                df.merge(t, 1, Integer::sum);
            }
        }
        log.info("Lexical index built: {} documents, {} terms", corpus.size(), df.size());
    }

    /** Fused retrieval: returns the top finalK documents, already ordered by fused score. */
    public List<SchemaDoc> retrieve(String query, int finalK) {
        int poolK = props.rag().denseK();
        List<String> dense = denseRank(query, poolK);
        List<String> lexical = lexicalRank(query, poolK);

        Map<String, Double> fused = new HashMap<>();
        addRrf(fused, dense);
        addRrf(fused, lexical);

        List<String> topIds = capPerTable(fused.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .map(Map.Entry::getKey)
                .toList(), finalK);

        log.info("schema search query=\"{}\" dense={} lexical={} fused top{}={}",
                query, dense.stream().limit(5).toList(), lexical.stream().limit(5).toList(), finalK, topIds);

        return topIds.stream().map(corpus::get).filter(java.util.Objects::nonNull).toList();
    }

    // ---------- Dense ----------

    private List<String> denseRank(String query, int k) {
        if (vectorStore == null) {
            return List.of();
        }
        try {
            List<Document> hits = vectorStore.similaritySearch(
                    SearchRequest.builder().query(query).topK(k).build());
            List<String> ids = new ArrayList<>(hits.size());
            for (Document d : hits) {
                if (corpus.containsKey(d.getId())) {
                    ids.add(d.getId());
                }
            }
            return ids;
        } catch (Exception e) {
            log.warn("Dense retrieval failed, falling back to lexical only: {}", e.getMessage());
            return List.of();
        }
    }

    // ---------- Lexical ----------

    private List<String> lexicalRank(String query, int k) {
        Set<String> qTerms = tokenize(query);
        int n = corpus.size();
        Map<String, Double> scores = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : docTerms.entrySet()) {
            double s = 0;
            for (String qt : qTerms) {
                if (e.getValue().contains(qt)) {
                    s += Math.log((n + 1.0) / (df.getOrDefault(qt, 0) + 1.0)) + 1.0; // IDF
                }
            }
            if (s > 0) {
                scores.put(e.getKey(), s);
            }
        }
        return capPerTable(scores.entrySet().stream()
                // ties: table documents before column documents
                .sorted((a, b) -> {
                    int c = Double.compare(b.getValue(), a.getValue());
                    return c != 0 ? c : Boolean.compare(b.getKey().startsWith("table:"), a.getKey().startsWith("table:"));
                })
                .map(Map.Entry::getKey)
                .toList(), k);
    }

    /** Keep at most {@code perTableCap} documents per table (documents without a table are never capped). */
    private List<String> capPerTable(List<String> rankedIds, int k) {
        Map<String, Integer> perTable = new HashMap<>();
        List<String> out = new java.util.ArrayList<>();
        for (String id : rankedIds) {
            if (out.size() >= k) {
                break;
            }
            SchemaDoc d = corpus.get(id);
            String table = d == null ? "" : d.table();
            if (!table.isBlank() && perTable.merge(table, 1, Integer::sum) > perTableCap) {
                continue;
            }
            out.add(id);
        }
        return out;
    }

    private static void addRrf(Map<String, Double> fused, List<String> ranked) {
        for (int i = 0; i < ranked.size(); i++) {
            fused.merge(ranked.get(i), 1.0 / (RRF_K + i + 1), Double::sum);
        }
    }

    /**
     * Tokenizer: runs of ASCII letters/digits become tokens (length ≥ 2, covering alipay/status/gmv/brand),
     * runs of CJK characters become adjacent-character bigrams (a single character stays a unigram). Case-insensitive.
     */
    static Set<String> tokenize(String text) {
        Set<String> terms = new LinkedHashSet<>();
        String s = text.toLowerCase();
        int i = 0, len = s.length();
        while (i < len) {
            char ch = s.charAt(i);
            if (isAsciiAlnum(ch)) {
                int j = i;
                while (j < len && isAsciiAlnum(s.charAt(j))) {
                    j++;
                }
                if (j - i >= 2) {
                    String word = s.substring(i, j);
                    terms.add(word);
                    // Light English singularization so "rentals"/"categories" match "rental"/"category"
                    if (word.length() > 4 && word.endsWith("ies")) {
                        terms.add(word.substring(0, word.length() - 3) + "y");
                    } else if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) {
                        terms.add(word.substring(0, word.length() - 1));
                    }
                }
                i = j;
            } else if (isCjk(ch)) {
                int j = i;
                while (j < len && isCjk(s.charAt(j))) {
                    j++;
                }
                if (j - i == 1) {
                    terms.add(s.substring(i, j));
                } else {
                    for (int p = i; p < j - 1; p++) {
                        terms.add(s.substring(p, p + 2));
                    }
                }
                i = j;
            } else {
                i++;
            }
        }
        return terms;
    }

    private static boolean isAsciiAlnum(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
    }

    private static boolean isCjk(char ch) {
        return ch >= '\u4e00' && ch <= '\u9fff';
    }
}
