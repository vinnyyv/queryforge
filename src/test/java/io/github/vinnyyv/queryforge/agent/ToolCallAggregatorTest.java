package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolCallAggregatorTest {

    private final ObjectMapper om = new ObjectMapper();

    private static AssistantMessage chunk(String text, List<AssistantMessage.ToolCall> calls) {
        return AssistantMessage.builder().content(text).toolCalls(calls).build();
    }

    private static AssistantMessage.ToolCall tc(String id, String name, String args) {
        return new AssistantMessage.ToolCall(id, "function", name, args);
    }

    @Test
    void geminiEmptyIdCallsAreKeptWithSyntheticIds() {
        // Spring AI 1.1.2's GoogleGenAiChatModel gives every functionCall an empty-string id
        ToolCallAggregator agg = new ToolCallAggregator(3);
        agg.accept(chunk("", List.of(
                tc("", "schema_search", "{\"query\":\"sales\"}"),
                tc("", "execute_sql", "{\"sql\":\"SELECT 1\"}"))));

        AssistantMessage msg = agg.build(om);

        assertThat(msg.getToolCalls()).hasSize(2);
        assertThat(msg.getToolCalls().get(0).id()).isEqualTo("call_r3_1");
        assertThat(msg.getToolCalls().get(0).name()).isEqualTo("schema_search");
        assertThat(msg.getToolCalls().get(1).id()).isEqualTo("call_r3_2");
        assertThat(msg.getToolCalls().get(1).arguments()).isEqualTo("{\"sql\":\"SELECT 1\"}");
    }

    @Test
    void openAiIncrementalFragmentsAreConcatenated() {
        ToolCallAggregator agg = new ToolCallAggregator(1);
        agg.accept(chunk("", List.of(tc("call_abc", "execute_sql", "{\"sql\":"))));
        agg.accept(chunk("", List.of(tc(null, null, "\"SELECT 1\"}"))));

        AssistantMessage msg = agg.build(om);

        assertThat(msg.getToolCalls()).singleElement().satisfies(c -> {
            assertThat(c.id()).isEqualTo("call_abc");
            assertThat(c.arguments()).isEqualTo("{\"sql\":\"SELECT 1\"}");
        });
    }

    @Test
    void textDeltasAreReturnedAndAccumulated() {
        ToolCallAggregator agg = new ToolCallAggregator(1);
        assertThat(agg.accept(chunk("Last month", List.of()))).isEqualTo("Last month");
        agg.accept(chunk(" the top category was Sports", List.of()));

        AssistantMessage msg = agg.build(om);

        assertThat(msg.getText()).isEqualTo("Last month the top category was Sports");
        assertThat(msg.hasToolCalls()).isFalse();
    }

    @Test
    void geminiThoughtSignaturesArePreserved() {
        byte[] sig = {1, 2, 3};
        ToolCallAggregator agg = new ToolCallAggregator(2);
        agg.accept(AssistantMessage.builder()
                .content("")
                .properties(Map.of(ToolCallAggregator.THOUGHT_SIGNATURES, List.of(sig)))
                .toolCalls(List.of(tc("", "execute_sql", "{\"sql\":\"SELECT 1\"}")))
                .build());

        AssistantMessage msg = agg.build(om);

        assertThat(msg.getMetadata().get(ToolCallAggregator.THOUGHT_SIGNATURES))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .containsExactly(sig);
    }

    @Test
    void truncatedArgumentsAreRepaired() {
        ToolCallAggregator agg = new ToolCallAggregator(1);
        agg.accept(chunk("", List.of(tc("", "execute_sql", "{\"sql\":\"SELECT 1\""))));

        assertThat(agg.build(om).getToolCalls().getFirst().arguments()).isEqualTo("{\"sql\":\"SELECT 1\"}");
    }
}
