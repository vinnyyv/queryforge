package io.github.vinnyyv.queryforge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Gemini connectivity smoke test (a real call, not a mock).
 * Needs GEMINI_API_KEY and the database passwords in the environment; skipped when they are not set.
 * Redis is off; only the LLM itself is verified.
 */
@SpringBootTest(properties = "agent.rag.redis-enabled=false")
@EnabledIfEnvironmentVariable(named = "GEMINI_API_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "APP_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "BIZ_DB_PASSWORD", matches = ".+")
class GeminiSmokeTest {

    @Autowired
    private ChatModel chatModel;

    @Autowired
    private EmbeddingModel embeddingModel;

    @Test
    void geminiChatResponds() {
        String reply = chatModel.call("Reply with exactly two words: all good");
        System.out.println("Gemini reply: " + reply);
        assertThat(reply).isNotBlank();
    }

    @Test
    void geminiEmbeddingHasConfiguredDimensions() {
        float[] v = embeddingModel.embed("Which film category has the most films?");
        assertThat(v).hasSize(768);
    }
}
