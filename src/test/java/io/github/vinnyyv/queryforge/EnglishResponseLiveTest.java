package io.github.vinnyyv.queryforge;

import io.github.vinnyyv.queryforge.agent.AgentEventListener;
import io.github.vinnyyv.queryforge.agent.AgentExecutor;
import io.github.vinnyyv.queryforge.agent.AgentResult;
import io.github.vinnyyv.queryforge.agent.AgentStep;
import io.github.vinnyyv.queryforge.agent.LlmErrors;
import io.github.vinnyyv.queryforge.tool.AgentTool;
import io.github.vinnyyv.queryforge.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static io.github.vinnyyv.queryforge.LanguageAssert.cjkRatio;
import static io.github.vinnyyv.queryforge.LanguageAssert.isMostlyEnglish;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

/**
 * Real Gemini + the real Sakila database: the answer must be in English and the numbers must be exact.
 * Covers a simple question, a follow-up using the conversation history, recovery after an SQL execution error, agent intermediate steps and streamed deltas.
 * The free tier has per-minute quotas and occasional overload timeouts, so retryable model errors (rate limit, timeout, unavailable) are retried after a wait.
 */
@SpringBootTest(properties = "agent.rag.redis-enabled=false")
@EnabledIfEnvironmentVariable(named = "GEMINI_API_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "APP_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "BIZ_DB_PASSWORD", matches = ".+")
class EnglishResponseLiveTest {

    @Autowired
    private AgentExecutor executor;

    @MockitoSpyBean
    private ToolRegistry toolRegistry;

    private record Captured(AgentResult result, String streamed, List<AgentStep> steps) {
    }

    private Captured ask(String question, List<Message> history) {
        StringBuilder deltas = new StringBuilder();
        List<AgentStep> steps = new ArrayList<>();
        AgentEventListener listener = new AgentEventListener() {
            @Override
            public void onTextDelta(int round, String delta) {
                deltas.append(delta);
            }

            @Override
            public void onStep(AgentStep step) {
                steps.add(step);
            }
        };
        AgentResult r = withRateLimitRetry(() -> executor.run(question, history, listener, List.of()));
        return new Captured(r, deltas.toString(), steps);
    }

    private static <T> T withRateLimitRetry(Supplier<T> call) {
        for (int attempt = 0; ; attempt++) {
            try {
                return call.get();
            } catch (RuntimeException e) {
                // External dependency: free-tier rate limits and overload timeouts are retryable; the test only cares about answer language and numbers
                if (attempt >= 3 || !LlmErrors.classify(e).retryable()) {
                    throw e;
                }
                try {
                    Thread.sleep(35_000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static void assertEnglish(String label, String text) {
        assertThat(isMostlyEnglish(text)).as(label + " should be English but was: " + text).isTrue();
    }

    @Test
    void simpleQuestionStreamsAnEnglishAnswerWithExactNumbers() {
        Captured c = ask("Which film category has the most films?", List.of());

        assertThat(c.result().success()).isTrue();
        assertEnglish("final answer", c.result().answer());
        assertEnglish("streamed deltas", c.streamed());
        assertThat(c.result().answer()).contains("Sports");                    // data values are quoted exactly
        assertThat(c.result().answer().replace(",", "")).contains("74");        // exact number
        assertThat(c.result().sql()).containsIgnoringCase("SELECT").containsIgnoringCase("film_category");
        c.steps().stream().filter(s -> "thought".equals(s.type()) || "reflection".equals(s.type()) || "route".equals(s.type()))
                .forEach(s -> assertThat(cjkRatio(s.output())).as(s.type() + ": " + s.output()).isLessThan(0.3));
    }

    @Test
    void followUpAnswerUsesTheConversationHistory() {
        List<Message> history = List.of(
                new UserMessage("Which film category has the most films?"),
                new AssistantMessage("The Sports category has the most films, with 74 films."));
        Captured c = ask("What about second place?", history);

        assertEnglish("follow-up answer", c.result().answer());
        assertThat(c.result().answer()).contains("Foreign");
    }

    @Test
    void answerAfterAnSqlExecutionErrorIsEnglish() {
        // Inject a realistic execution error into the first execute_sql call, to verify the answer and intermediate text stay English after self-correction
        AtomicBoolean failed = new AtomicBoolean(false);
        doAnswer(inv -> failed.compareAndSet(false, true)
                ? AgentTool.ToolOutput.fail("{\"error\":\"SQL_ERROR\",\"code\":\"EXECUTION_FAILED\","
                + "\"message\":\"SQL execution failed: Unknown column 'o.amount' in 'field list'\"}")
                : inv.callRealMethod()).when(toolRegistry).dispatch(eq("execute_sql"), anyString());

        Captured c = ask("Which country has the most customers?", List.of());

        assertThat(failed.get()).isTrue();
        assertThat(c.steps()).anyMatch(s -> "execute_sql".equals(s.name()) && s.error());
        assertEnglish("answer after SQL error", c.result().answer());
        assertThat(c.result().answer()).contains("India");
    }
}
