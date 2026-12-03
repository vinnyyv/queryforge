package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.vinnyyv.queryforge.config.AgentProperties;
import io.github.vinnyyv.queryforge.tool.AgentTool;
import io.github.vinnyyv.queryforge.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Reproduces a real failure from the Gemini evaluation: the model called only schema_search for several rounds and never wrote SQL.
 * A scripted fake ChatModel drives the hand-written ReAct loop and verifies that SEARCH_LOOP_REMINDER is injected once after round 3,
 * and that the reminder really reaches the messages sent to the model in the next round (Gemini style: tool call ids are empty strings).
 */
class AgentExecutorSearchLoopTest {

    private static AgentProperties props() {
        return new AgentProperties(10,
                new AgentProperties.Sql(3, 10, 200),
                new AgentProperties.BizDatasource("url", "u", "p"),
                new AgentProperties.Rag("localhost", 6380, 8, 20),
                new AgentProperties.Memory(20),
                new AgentProperties.Reflect(false, 1),
                new AgentProperties.Router(true, 7, 10));
    }

    private static Flux<ChatResponse> reply(AssistantMessage msg) {
        return Flux.just(new ChatResponse(List.of(new Generation(msg))));
    }

    private static AssistantMessage call(String name, String args) {
        return AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("", "function", name, args))).build();
    }

    @Test
    void searchLoopTriggersOneReminderThenAgentWritesSql() {
        List<List<Message>> prompts = new ArrayList<>();
        AtomicInteger round = new AtomicInteger();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.stream(any(Prompt.class))).thenAnswer(inv -> {
            Prompt p = inv.getArgument(0);
            prompts.add(new ArrayList<>(p.getInstructions()));
            return switch (round.incrementAndGet()) {
                case 1, 2, 3 -> reply(call("schema_search", "{\"query\":\"shipping city\"}"));
                case 4 -> reply(call("execute_sql", "{\"sql\":\"SELECT 274 AS n\"}"));
                default -> reply(AssistantMessage.builder().content("There are 274 such users.").build());
            };
        });

        ToolRegistry tools = mock(ToolRegistry.class);
        when(tools.toolCallbacks()).thenReturn(List.of());
        when(tools.dispatch(eq("schema_search"), anyString())).thenReturn(AgentTool.ToolOutput.ok("## user_address ..."));
        when(tools.dispatch(eq("execute_sql"), anyString()))
                .thenReturn(AgentTool.ToolOutput.ok("{\"rowCount\":1,\"rows\":[{\"n\":\"274\"}]}"));

        QuestionRouter router = mock(QuestionRouter.class);
        when(router.route(anyString())).thenReturn(new RouteDecision(Tier.SIMPLE, true, false, 7, "test"));

        AgentExecutor executor = new AgentExecutor(chatModel, tools, props(), new ObjectMapper(),
                mock(Critic.class), router, io.github.vinnyyv.queryforge.rag.TestCatalogs.sakilaLike());

        AgentResult result = executor.run("How many users have a registration city different from their shipping city?");

        assertThat(result.success()).isTrue();
        assertThat(result.answer()).isEqualTo("There are 274 such users.");
        assertThat(result.steps()).filteredOn(s -> "guardrail".equals(s.type())).hasSize(1);
        // The last message sent to the model in round 4 is the reminder
        Message lastOfRound4 = prompts.get(3).getLast();
        assertThat(lastOfRound4).isInstanceOf(UserMessage.class);
        assertThat(lastOfRound4.getText()).isEqualTo(AgentPrompts.SEARCH_LOOP_REMINDER);
        // The system prompt carries the current date (constrains year/month statements in the answer)
        assertThat(prompts.getFirst().getFirst().getText()).contains("Current date:");
        // Gemini's empty-id tool calls got synthetic local ids and were dispatched normally
        assertThat(result.steps()).filteredOn(s -> "tool_call".equals(s.type())).hasSize(4);
    }
}
