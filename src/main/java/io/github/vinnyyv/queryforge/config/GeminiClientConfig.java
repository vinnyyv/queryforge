package io.github.vinnyyv.queryforge.config;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * Custom Gemini {@link Client} that replaces the one the Google GenAI starter would create (its bean is @ConditionalOnMissingBean).
 * <p>
 * Why: the google-genai SDK sets OkHttp's connect/read/write timeouts to 0 (infinite) by default, its retry interceptor
 * makes up to 5 attempts with backoff up to 60 s, and Spring AI's streaming path does not use RetryTemplate at all.
 * Under load a single streamed request hung for &gt;5 minutes, leaving the SSE client waiting. This config sets:
 * <ul>
 *   <li>a total time limit per model call (OkHttp callTimeout, covering connect, retries and the whole stream);</li>
 *   <li>bounded retries on 408/429/5xx only, with fewer attempts and a lower backoff cap. The SDK only retries once it has an
 *       HTTP error status, before any text has been streamed, so SSE never sends duplicates;</li>
 *   <li>a clear error when the key is missing (the starter would fall into the Vertex AI branch and report "project-id must be set").</li>
 * </ul>
 */
@Configuration
public class GeminiClientConfig {

    private static final Logger log = LoggerFactory.getLogger(GeminiClientConfig.class);

    @Bean
    public Client googleGenAiClient(
            @Value("${spring.ai.google.genai.api-key:}") String apiKey,
            @Value("${agent.llm.timeout-seconds:60}") int timeoutSeconds,
            @Value("${agent.llm.max-attempts:3}") int maxAttempts,
            @Value("${agent.llm.max-retry-delay-seconds:4}") double maxRetryDelaySeconds) {
        if (!StringUtils.hasText(apiKey)) {
            throw new IllegalStateException(
                    "GEMINI_API_KEY is not set: export it in the startup environment (Google AI Studio API key); never put the key in config files");
        }
        log.info("Gemini client: {}s per call, up to {} attempts (408/429/5xx only)", timeoutSeconds, maxAttempts);
        return buildClient(apiKey, timeoutSeconds * 1000, maxAttempts, maxRetryDelaySeconds, null);
    }

    /** Package-private so tests can point baseUrl at a local fake server that hangs or always returns 503, verifying timeout and retries offline */
    static Client buildClient(String apiKey, int timeoutMillis, int maxAttempts, double maxRetryDelaySeconds,
                              String baseUrl) {
        HttpRetryOptions retry = HttpRetryOptions.builder()
                .attempts(Math.max(1, maxAttempts))
                .initialDelay(0.5)
                .maxDelay(maxRetryDelaySeconds)
                .expBase(2.0)
                .httpStatusCodes(408, 429, 500, 502, 503, 504)
                .build();
        HttpOptions.Builder http = HttpOptions.builder()
                .timeout(timeoutMillis)
                .retryOptions(retry);
        if (baseUrl != null) {
            http.baseUrl(baseUrl);
        }
        return Client.builder().apiKey(apiKey).httpOptions(http.build()).build();
    }
}
