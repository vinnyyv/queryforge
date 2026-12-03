package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregates the chunks of one streamed response into a single AssistantMessage (used by {@link AgentExecutor#streamOneRound}).
 * <p>
 * It supports two providers' tool-call chunk shapes:
 * <ul>
 *   <li><b>OpenAI incremental protocol</b>: the first chunk carries id + name, later chunks have no id and only append arguments;</li>
 *   <li><b>Gemini</b>: each functionCall arrives complete in one part, but Spring AI 1.1.2 always sets the id to an empty string
 *       (the Gemini protocol has no call id; tool results are matched by function name).</li>
 * </ul>
 * Rules: id present → new call; no id but a name → also a new call (Gemini), with a synthetic local id;
 * no id and no name → append to the previous call (OpenAI continuation). Synthetic ids are only used inside this loop to
 * pair tool calls with tool responses and for the trace; Gemini is unaffected (it matches by name).
 * <p>
 * Gemini thoughtSignatures metadata is preserved too: 2.5/3 thinking models expect the previous functionCall's
 * thought signature back, and dropping it when rebuilding the message can get later rounds rejected or degrade reasoning.
 */
final class ToolCallAggregator {

    private static final Logger log = LoggerFactory.getLogger(ToolCallAggregator.class);

    static final String THOUGHT_SIGNATURES = "thoughtSignatures";

    private record Draft(String id, String name, StringBuilder arguments) {
    }

    private final int round;
    private final StringBuilder text = new StringBuilder();
    private final List<Draft> drafts = new ArrayList<>();
    private final List<Object> thoughtSignatures = new ArrayList<>();

    ToolCallAggregator(int round) {
        this.round = round;
    }

    /** Absorbs one chunk; returns its text delta (may be null) so the caller can push it immediately */
    String accept(AssistantMessage out) {
        String delta = out.getText();
        if (delta != null && !delta.isEmpty()) {
            text.append(delta);
        }
        Object sigs = out.getMetadata() == null ? null : out.getMetadata().get(THOUGHT_SIGNATURES);
        if (sigs instanceof List<?> list) {
            thoughtSignatures.addAll(list);
        }
        for (AssistantMessage.ToolCall tc : out.getToolCalls()) {
            boolean hasId = tc.id() != null && !tc.id().isBlank();
            boolean hasName = tc.name() != null && !tc.name().isBlank();
            if (hasId || hasName) {
                String id = hasId ? tc.id() : "call_r" + round + "_" + (drafts.size() + 1);
                drafts.add(new Draft(id, tc.name(), new StringBuilder(nullToEmpty(tc.arguments()))));
            } else if (!drafts.isEmpty()) {
                drafts.getLast().arguments().append(nullToEmpty(tc.arguments()));
            } else {
                log.warn("Dropping a tool-call chunk with no id, no name and no previous call: args={}", tc.arguments());
            }
        }
        return delta;
    }

    /**
     * Builds the aggregated message. Streams occasionally drop the tail of the arguments, and corrupt JSON sent back would be
     * rejected and kill the loop, so repair it first (close brackets; if that fails, fall back to "{}" and let the tool error self-correct).
     */
    AssistantMessage build(ObjectMapper objectMapper) {
        List<AssistantMessage.ToolCall> toolCalls = drafts.stream()
                .map(d -> {
                    String raw = d.arguments().toString();
                    String args = ToolCallJsonRepair.repair(raw, objectMapper);
                    if (!args.equals(raw)) {
                        log.warn("Repaired invalid tool-call JSON: name={} original={} repaired={}", d.name(), raw, args);
                    }
                    return new AssistantMessage.ToolCall(d.id(), "function", d.name(), args);
                })
                .toList();
        Map<String, Object> metadata = new HashMap<>();
        if (!thoughtSignatures.isEmpty()) {
            metadata.put(THOUGHT_SIGNATURES, new ArrayList<>(thoughtSignatures));
        }
        return AssistantMessage.builder()
                .content(text.toString())
                .properties(metadata)
                .toolCalls(toolCalls)
                .build();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
