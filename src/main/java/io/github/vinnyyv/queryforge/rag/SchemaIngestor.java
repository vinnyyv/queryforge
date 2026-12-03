package io.github.vinnyyv.queryforge.rag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import redis.clients.jedis.JedisPooled;

import java.util.List;
import java.util.Set;

/**
 * At startup, embeds the multi-granularity schema documents (tables, columns, values; hundreds of them) and writes them to Redis.
 * <p>
 * Old documents are cleared by key prefix first, then everything is re-ingested: document ids change as the schema evolves, and a plain
 * upsert would leave stale documents behind and pollute retrieval. The corpus is static and fixed at startup, so re-ingesting everything
 * keeps the indexed content in sync with the database. Documents are added in batches to stay under the embedding API's batch limit.
 */
@Component
@ConditionalOnProperty(prefix = "agent.rag", name = "redis-enabled", havingValue = "true", matchIfMissing = true)
public class SchemaIngestor implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaIngestor.class);
    private static final String KEY_PATTERN = "schema:*";
    private static final int BATCH = 10; // embedding requests are sent in small batches to stay under the API's per-request limit

    private final RedisVectorStore vectorStore;
    private final JedisPooled jedis;

    private final SchemaCatalog catalog;

    public SchemaIngestor(RedisVectorStore vectorStore, JedisPooled jedis, SchemaCatalog catalog) {
        this.vectorStore = vectorStore;
        this.jedis = jedis;
        this.catalog = catalog;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Set<String> stale = jedis.keys(KEY_PATTERN);
            if (stale != null && !stale.isEmpty()) {
                jedis.del(stale.toArray(new String[0]));
                log.info("Cleared {} old schema documents", stale.size());
            }

            List<Document> docs = catalog.documents().stream()
                    .map(SchemaModel.SchemaDoc::toDocument)
                    .toList();
            long start = System.currentTimeMillis();
            for (int i = 0; i < docs.size(); i += BATCH) {
                vectorStore.add(docs.subList(i, Math.min(i + BATCH, docs.size())));
            }
            log.info("Schema documents ingested: {} documents in {} ms", docs.size(), System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.warn("Redis vector store unavailable, skipping schema ingestion (falling back to lexical retrieval): {}", e.getMessage());
        }
    }
}
