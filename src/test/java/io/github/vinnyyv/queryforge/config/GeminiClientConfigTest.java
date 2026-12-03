package io.github.vinnyyv.queryforge.config;

import com.google.genai.Client;
import com.sun.net.httpserver.HttpServer;
import io.github.vinnyyv.queryforge.agent.LlmErrors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Offline verification of the Gemini call timeout and bounded retries (no key, no external network):
 * the SDK baseUrl points at a local fake service that reproduces "requests hang under load" and "persistent 503",
 * and the real GoogleGenAiChatModel streaming path is used (the agent loop uses stream).
 */
class GeminiClientConfigTest {

    private final List<AutoCloseable> resources = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (AutoCloseable r : resources) {
            r.close();
        }
    }

    private static GoogleGenAiChatModel chatModel(Client client) {
        return GoogleGenAiChatModel.builder()
                .genAiClient(client)
                .defaultOptions(GoogleGenAiChatOptions.builder().model("gemini-test").build())
                .build();
    }

    private static Throwable consumeStream(GoogleGenAiChatModel model) {
        return catchThrowable(() -> {
            for (ChatResponse ignored : model.stream(new Prompt("hi")).toIterable()) {
                // drain
            }
        });
    }

    @Test
    void hangingServerIsCutOffByTimeout() throws Exception {
        // Accepts connections but never responds: reproduces the SDK default (no timeout) hanging for more than 5 minutes
        ServerSocket server = new ServerSocket(0);
        resources.add(server);
        List<Socket> held = new ArrayList<>();
        Thread acceptor = Thread.ofVirtual().start(() -> {
            try {
                while (!server.isClosed()) {
                    held.add(server.accept());
                }
            } catch (Exception ignored) {
                // closed
            }
        });
        resources.add(acceptor::interrupt);

        Client client = GeminiClientConfig.buildClient("test-key", 1_500, 1, 1.0,
                "http://127.0.0.1:" + server.getLocalPort() + "/");
        long start = System.currentTimeMillis();
        Throwable t = consumeStream(chatModel(client));
        long elapsed = System.currentTimeMillis() - start;

        assertThat(t).isNotNull();
        assertThat(LlmErrors.classify(t).code()).isEqualTo("LLM_TIMEOUT");
        assertThat(elapsed).isBetween(1_000L, 8_000L);
        for (Socket s : held) {
            s.close();
        }
    }

    @Test
    void persistent503IsRetriedABoundedNumberOfTimes() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            byte[] body = "{\"error\":{\"code\":503,\"message\":\"high demand\",\"status\":\"UNAVAILABLE\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        resources.add(() -> server.stop(0));

        Client client = GeminiClientConfig.buildClient("test-key", 20_000, 3, 0.5,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/");
        long start = System.currentTimeMillis();
        Throwable t = consumeStream(chatModel(client));
        long elapsed = System.currentTimeMillis() - start;

        assertThat(hits.get()).isEqualTo(3);
        var err = LlmErrors.classify(t);
        assertThat(err.code()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(err.retryable()).isTrue();
        assertThat(elapsed).isLessThan(10_000L);
    }

    @Test
    void missingKeyFailsWithClearMessage() {
        assertThatThrownBy(() -> new GeminiClientConfig().googleGenAiClient("", 60, 3, 4))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GEMINI_API_KEY");
    }
}
