package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.vinnyyv.queryforge.config.AgentProperties;
import io.github.vinnyyv.queryforge.tool.AgentTool;
import io.github.vinnyyv.queryforge.tool.ExecuteSqlTool;
import io.github.vinnyyv.queryforge.tool.GuardedSqlExecutor;
import io.github.vinnyyv.queryforge.tool.SqlGuard;
import io.github.vinnyyv.queryforge.tool.SqlRejectedException;
import io.github.vinnyyv.queryforge.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.jdbc.core.JdbcTemplate;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static io.github.vinnyyv.queryforge.LanguageAssert.cjkRatio;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Deterministic regression (no model calls): every text we generate ourselves that is shown to the user or sent back to the model must be English:
 * the prompt language rule, route steps, Critic steps, guardrails, termination messages, SQL validation/execution errors and model errors.
 */
class EnglishMessagesTest {

    private static AgentProperties props() {
        return new AgentProperties(10,
                new AgentProperties.Sql(3, 10, 200),
                new AgentProperties.BizDatasource("url", "u", "p"),
                new AgentProperties.Rag("localhost", 6380, 8, 20),
                new AgentProperties.Memory(20),
                new AgentProperties.Reflect(true, 1),
                new AgentProperties.Router(true, 7, 10));
    }

    @Test
    void everyPromptCarriesTheEnglishLanguageRule() {
        var catalog = io.github.vinnyyv.queryforge.rag.TestCatalogs.sakilaLike();
        String system = AgentPrompts.systemPrompt(catalog);
        assertThat(system).contains(AgentPrompts.LANGUAGE_RULE).contains("Never translate SQL")
                .doesNotContain("{domain}", "{database}", "{searchHint}", "{domainRules}");
        assertThat(AgentPrompts.chitchatPrompt(catalog)).contains(AgentPrompts.LANGUAGE_RULE).doesNotContain("{domain}");
        assertThat(AgentPrompts.criticPrompt(catalog)).contains("one English sentence").doesNotContain("{domainChecks}");
        assertThat(AgentPrompts.withToday(system)).contains("Current date:");
        // The prompts themselves are English
        for (String p : List.of(system, AgentPrompts.chitchatPrompt(catalog), AgentPrompts.criticPrompt(catalog),
                AgentPrompts.CHART_REMINDER, AgentPrompts.SEARCH_LOOP_REMINDER, AgentPrompts.REFLECTION_REVISE_TEMPLATE)) {
            assertThat(cjkRatio(p)).isLessThan(0.02);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Which category had the highest sales last month?", "Order count by city", "hello", "Which film was rented the most?",
            "What is the average rental rate?", "Hello, how many rentals are there?", "Show me payments per month"})
    void routeStepIsEnglish(String question) {
        String text = new QuestionRouter(props()).route(question).describe();
        assertThat(text).startsWith("Route: ");
        assertThat(cjkRatio(text)).as(text).isLessThan(0.1); // only the matched keyword itself may be quoted
    }

    @Test
    void englishQuestionsAreRoutedByTheirMeaning() {
        QuestionRouter r = new QuestionRouter(props());
        assertThat(r.route("Which category had the highest sales last month?").tier()).isEqualTo(Tier.COMPLEX);
        assertThat(r.route("Order count by city").tier()).isEqualTo(Tier.SIMPLE);
        assertThat(r.route("hello").tier()).isEqualTo(Tier.CHITCHAT);
        assertThat(r.route("shipping fees").tier()).isNotEqualTo(Tier.CHITCHAT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DROP TABLE x", "SELECT 1; SELECT 2", "SELECT * FROM t -- c", "SELECT SLEEP(1)",
            "SELECT * FROM mysql.user", "SELECT * FROM t FOR UPDATE", "SELECT @@version", "SELECT 'x", "SELEC * FROM t", " "})
    void sqlGuardRejectionsAreEnglish(String sql) {
        try {
            SqlGuard.validate(sql);
        } catch (SqlRejectedException e) {
            assertThat(cjkRatio(e.getMessage())).as(e.getMessage()).isZero();
            return;
        }
        throw new AssertionError("expected rejection: " + sql);
    }

    @Test
    void sqlToolErrorsAreEnglish() throws Exception {
        ObjectMapper om = new ObjectMapper();
        ExecuteSqlTool tool = new ExecuteSqlTool(new GuardedSqlExecutor(mock(JdbcTemplate.class)), props(), om);
        for (String args : List.of("{\"sql\":\"DELETE FROM orders\"}", "not json")) {
            AgentTool.ToolOutput out = tool.execute(args);
            assertThat(out.error()).isTrue();
            assertThat(cjkRatio(out.content())).as(out.content()).isZero();
        }
    }

    @Test
    void llmErrorMessagesAreEnglish() {
        for (int status : new int[]{400, 404, 408, 429, 500, 503, 999}) {
            assertThat(cjkRatio(LlmErrors.fromStatus(status).message())).isZero();
        }
    }

    @Test
    void agentStepsAndTerminationMessagesAreEnglish() {
        // Scripted model: keeps calling execute_sql and keeps failing, which triggers the consecutive-failure stop; no Critic involved
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenAnswer(inv -> Flux.just(new ChatResponse(List.of(new Generation(
                AssistantMessage.builder().content("").toolCalls(List.of(
                        new AssistantMessage.ToolCall("", "function", "execute_sql", "{\"sql\":\"SELECT x FROM t\"}"))).build())))));
        ToolRegistry tools = mock(ToolRegistry.class);
        when(tools.toolCallbacks()).thenReturn(List.of());
        when(tools.dispatch(anyString(), anyString())).thenReturn(AgentTool.ToolOutput.fail(
                "{\"error\":\"SQL_ERROR\",\"code\":\"EXECUTION_FAILED\",\"message\":\"SQL execution failed: Unknown column 'x'\"}"));
        QuestionRouter router = new QuestionRouter(props());
        AgentExecutor ex = new AgentExecutor(model, tools, props(), new ObjectMapper(), mock(Critic.class), router,
                io.github.vinnyyv.queryforge.rag.TestCatalogs.sakilaLike());

        AgentResult r = ex.run("Which film category has the most films?");

        assertThat(r.success()).isFalse();
        assertThat(r.answer()).startsWith("The query failed");
        r.steps().forEach(s -> assertThat(cjkRatio(s.output())).as(s.type() + ": " + s.output()).isLessThan(0.1));
    }

    @Test
    void criticStepTextIsEnglish() {
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenAnswer(inv -> Flux.just(new ChatResponse(List.of(new Generation(
                AssistantMessage.builder().content("").toolCalls(List.of(
                        new AssistantMessage.ToolCall("", "function", "execute_sql", "{\"sql\":\"SELECT 1 AS n\"}"))).build())))))
                .thenAnswer(inv -> Flux.just(new ChatResponse(List.of(new Generation(
                        AssistantMessage.builder().content("The total is 1.").build())))));
        ToolRegistry tools = mock(ToolRegistry.class);
        when(tools.toolCallbacks()).thenReturn(List.of());
        when(tools.dispatch(anyString(), anyString())).thenReturn(AgentTool.ToolOutput.ok("{\"rowCount\":1,\"rows\":[{\"n\":\"1\"}]}"));
        Critic critic = mock(Critic.class);
        when(critic.review(anyString(), anyString(), anyString(), anyString())).thenReturn(new Critic.Critique(true, null));
        AgentExecutor ex = new AgentExecutor(model, tools, props(), new ObjectMapper(), critic, new QuestionRouter(props()),
                io.github.vinnyyv.queryforge.rag.TestCatalogs.sakilaLike());

        AgentResult r = ex.run("What is the total revenue?");

        assertThat(r.steps()).filteredOn(s -> "reflection".equals(s.type()))
                .singleElement().satisfies(s -> assertThat(s.output()).isEqualTo("Critic approved the result"));
        assertThat(Map.of("answer", r.answer())).containsEntry("answer", "The total is 1.");
    }
}
