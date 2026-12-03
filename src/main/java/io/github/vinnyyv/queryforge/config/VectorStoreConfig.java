package io.github.vinnyyv.queryforge.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import redis.clients.jedis.JedisPooled;

/**
 * Redis vector store (RediSearch), assembled by hand. The starter's auto-configuration is deliberately not used:
 * index name, prefix and metadata fields are declared explicitly so behaviour is predictable.
 * Embeddings come from Gemini gemini-embedding-001 (the EmbeddingModel auto-configured by the Google GenAI starter).
 * The index name includes the vector dimension, so changing the embedding model or dimension creates a new index and never clashes with an old one.
 * <p>
 * Redis is optional: even with redis-enabled=true, a missing Redis or one without the RediSearch module does not block startup.
 * FT._LIST is used as a liveness probe; if it fails, index creation is skipped (initializeSchema=false) and dense retrieval in
 * {@code HybridSchemaRetriever} falls back to lexical retrieval on error. The dimension comes from configuration, so startup never calls the embedding API.
 */
@Configuration
@ConditionalOnProperty(prefix = "agent.rag", name = "redis-enabled", havingValue = "true", matchIfMissing = true)
public class VectorStoreConfig {

    @Bean
    public JedisPooled jedisPooled(AgentProperties props) {
        return new JedisPooled(props.rag().redisHost(), props.rag().redisPort());
    }

    private static final Logger log = LoggerFactory.getLogger(VectorStoreConfig.class);

    @Bean
    public RedisVectorStore vectorStore(JedisPooled jedisPooled, EmbeddingModel embeddingModel,
            @Value("${spring.ai.google.genai.embedding.text.options.dimensions:768}") int dimensions) {
        boolean searchAvailable = redisSearchAvailable(jedisPooled);
        return RedisVectorStore.builder(jedisPooled, embeddingModel)
                .indexName("schema-knowledge-idx-" + dimensions)
                .prefix("schema:")
                .metadataFields(
                        RedisVectorStore.MetadataField.tag("type"),
                        RedisVectorStore.MetadataField.tag("name"),
                        RedisVectorStore.MetadataField.tag("table"))
                .initializeSchema(searchAvailable)
                .build();
    }

    /** FT._LIST covers both "Redis is not running" and "plain Redis without the RediSearch module" */
    private static boolean redisSearchAvailable(JedisPooled jedis) {
        try {
            jedis.ftList();
            return true;
        } catch (Exception e) {
            log.warn("Redis vector store unavailable, skipping index creation; schema_search falls back to lexical retrieval: {}", e.getMessage());
            return false;
        }
    }
}
