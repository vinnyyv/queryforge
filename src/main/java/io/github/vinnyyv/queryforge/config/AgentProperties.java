package io.github.vinnyyv.queryforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Agent behaviour settings, mapped from the agent.* section of application.yml.
 */
@ConfigurationProperties(prefix = "agent")
public record AgentProperties(int maxRounds, Sql sql, BizDatasource bizDatasource, Rag rag, Memory memory,
                              Reflect reflect, Router router) {

    public record Sql(int maxRetries, int timeoutSeconds, int maxRows) {
    }

    /**
     * Adaptive complexity routing. Before the ReAct loop, a question is assigned a tier (chit-chat / simple / complex),
     * which dynamically decides whether to use tools, the maximum rounds and whether the Critic reviews:
     * the global "should the Critic be on" dilemma becomes a per-question decision.
     *
     * @param enabled          whether routing is on; false falls back to the original behaviour (always COMPLEX + the global reflect switch),
     *                         used for A/B comparison of routing on vs off
     * @param simpleMaxRounds  max rounds for SIMPLE (simple counts, detail lookups, ambiguous dimensions; shorter and cheaper)
     * @param complexMaxRounds max rounds for COMPLEX (definition-sensitive questions, room for self-correction and review)
     */
    public record Router(boolean enabled, int simpleMaxRounds, int complexMaxRounds) {
    }

    /**
     * Critic (semantic review) settings.
     *
     * @param enabled        whether the semantic review before converging is on
     * @param maxReflections maximum revisions per conversation turn (prevents the Critic and the agent from ping-ponging and burning tokens)
     */
    public record Reflect(boolean enabled, int maxReflections) {
    }

    public record BizDatasource(String url, String username, String password) {
    }

    /**
     * @param topK   number of documents schema_search returns after fusion
     * @param denseK candidate pool size for each of the dense and lexical lists before RRF fusion; should be &gt;= topK
     */
    public record Rag(String redisHost, int redisPort, int topK, int denseK) {
    }

    public record Memory(int windowSize) {
    }
}
