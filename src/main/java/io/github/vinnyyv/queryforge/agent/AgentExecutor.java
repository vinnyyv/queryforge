package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.vinnyyv.queryforge.config.AgentProperties;
import io.github.vinnyyv.queryforge.tool.AgentTool;
import io.github.vinnyyv.queryforge.tool.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Hand-written ReAct loop, the core of this project. Framework auto tool execution is deliberately not used:
 * the loop owns the message list, parses and dispatches tool calls, limits rounds and self-corrects on errors:
 * <pre>
 * question → [model reasoning → tool call → result fed back] × N → final answer
 * </pre>
 * Termination (whichever comes first): the model stops calling tools (normal convergence),
 * the round limit is reached, or execute_sql fails too many times in a row.
 * <p>
 * Every model call is streamed ({@link #streamOneRound}): text deltas are pushed to the
 * {@link AgentEventListener} as they arrive (the source of the SSE typing effect), tool-call chunks are aggregated by hand.
 */
@Service
public class AgentExecutor {

    private static final Logger log = LoggerFactory.getLogger(AgentExecutor.class);

    /** After this many rounds of schema_search without running SQL, inject SEARCH_LOOP_REMINDER once */
    static final int SEARCH_LOOP_THRESHOLD = 3;

    private final ChatModel chatModel;
    private final ToolRegistry toolRegistry;
    private final AgentProperties props;
    private final ObjectMapper objectMapper;
    private final Critic critic;
    private final QuestionRouter router;

    private final io.github.vinnyyv.queryforge.rag.SchemaCatalog catalog;

    @org.springframework.beans.factory.annotation.Autowired
    public AgentExecutor(ChatModel chatModel, ToolRegistry toolRegistry,
                         AgentProperties props, ObjectMapper objectMapper, Critic critic,
                         QuestionRouter router, io.github.vinnyyv.queryforge.rag.SchemaCatalog catalog) {
        this.chatModel = chatModel;
        this.toolRegistry = toolRegistry;
        this.props = props;
        this.objectMapper = objectMapper;
        this.critic = critic;
        this.router = router;
        this.catalog = catalog;
    }

    public AgentResult run(String question) {
        return run(question, List.of());
    }

    public AgentResult run(String question, List<Message> history) {
        return run(question, history, AgentEventListener.NOOP);
    }

    public AgentResult run(String question, List<Message> history, AgentEventListener listener) {
        return run(question, history, listener, List.of());
    }

    /**
     * @param history  truncated conversation history (user/assistant pairs), placed after the system prompt and
     *                 before this question so the model can resolve follow-ups like "what about second place?"
     * @param listener real-time event callback (text deltas / tool execution), the source of SSE streaming
     * @param media    images attached to this question (dashboard or table screenshots); empty means text only.
     *                 Images are attached to the first user message only; later tool rounds reuse the same message list.
     */
    public AgentResult run(String question, List<Message> history, AgentEventListener listener, List<Media> media) {
        List<AgentStep> steps = new ArrayList<>();

        // Adaptive complexity routing: before the loop, pick a tier that decides tools / max rounds / Critic.
        // The decision is recorded as a route step (round 0) in the trace, so "why was it routed this way" can be replayed.
        RouteDecision decision = router.route(question);
        log.info("Route: {} | {}", decision.tier(), decision.reason());
        AgentStep routeStep = AgentStep.route(decision.describe());
        steps.add(routeStep);
        listener.onStep(routeStep);

        // CHITCHAT short-circuit: greetings/meta questions skip tools, retrieval and the Critic; one LLM call answers
        if (!decision.usesTools()) {
            return chitchat(question, history, media, listener, steps);
        }

        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(AgentPrompts.withToday(AgentPrompts.systemPrompt(catalog))));
        messages.addAll(history);
        messages.add(buildUserMessage(question, media));

        // Key point: internalToolExecutionEnabled(false) makes the framework return tool calls instead of running them
        ToolCallingChatOptions options = ToolCallingChatOptions.builder()
                .toolCallbacks(toolRegistry.toolCallbacks())
                .internalToolExecutionEnabled(false)
                .build();

        String lastSql = null;
        String lastQueryResult = null;
        String lastChartOption = null;
        int consecutiveSqlFailures = 0;
        boolean chartReminderSent = false;
        int reflectionsUsed = 0;
        int searchOnlyRounds = 0;
        boolean searchReminderSent = false;

        for (int round = 1; round <= decision.maxRounds(); round++) {
            log.debug("ReAct round {}, {} messages", round, messages.size());
            AssistantMessage assistant = streamOneRound(messages, options, round, listener);

            // The model stopped calling tools => converged; the text is the final answer.
            // The final answer is not recorded as a thought step: it already lives in AgentResult.answer / trace.answer,
            // and recording it would duplicate it in the trace and make the frontend flicker
            if (!assistant.hasToolCalls()) {
                // Chart fallback: if the result is clearly chartable but no chart was drawn, interrupt once (see CHART_REMINDER)
                if (!chartReminderSent && lastChartOption == null && looksChartable(lastQueryResult)) {
                    chartReminderSent = true;
                    log.info("Result looks chartable but no chart was rendered; injecting chart reminder");
                    // The interrupted draft becomes a thought step so it is not lost in the UI/trace
                    if (assistant.getText() != null && !assistant.getText().isBlank()) {
                        AgentStep thought = AgentStep.thought(round, assistant.getText());
                        steps.add(thought);
                        listener.onStep(thought);
                    }
                    AgentStep guardrail = AgentStep.guardrail(round, AgentPrompts.CHART_REMINDER);
                    steps.add(guardrail);
                    listener.onStep(guardrail);
                    messages.add(assistant);
                    messages.add(new UserMessage(AgentPrompts.CHART_REMINDER));
                    continue;
                }

                // Semantic review (Reflexion): SQL that runs is not necessarily right. Before converging, an independent Critic
                // reviews it; "revise" sends the loop back, with a cap to avoid ping-pong. Only reviews when SQL actually ran.
                if (decision.reflectEnabled() && reflectionsUsed < props.reflect().maxReflections()
                        && lastSql != null && lastQueryResult != null) {
                    reflectionsUsed++;
                    Critic.Critique critique = critic.review(question, lastSql, lastQueryResult, assistant.getText());
                    if (!critique.pass()) {
                        log.info("Critic requested a revision: {}", critique.issue());
                        // The draft becomes a thought step so it is not lost (the frontend clears the answer area for the rewrite)
                        if (assistant.getText() != null && !assistant.getText().isBlank()) {
                            AgentStep draft = AgentStep.thought(round, assistant.getText());
                            steps.add(draft);
                            listener.onStep(draft);
                        }
                        AgentStep reflection = AgentStep.reflection(round, "Critic requested a revision: " + critique.issue());
                        steps.add(reflection);
                        listener.onStep(reflection);
                        messages.add(assistant);
                        messages.add(new UserMessage(
                                AgentPrompts.REFLECTION_REVISE_TEMPLATE.replace("{issue}", critique.issue())));
                        continue;
                    }
                    AgentStep reflection = AgentStep.reflection(round, "Critic approved the result");
                    steps.add(reflection);
                    listener.onStep(reflection);
                }
                return new AgentResult(true, assistant.getText(), lastSql, lastQueryResult, lastChartOption, steps);
            }

            if (assistant.getText() != null && !assistant.getText().isBlank()) {
                AgentStep thought = AgentStep.thought(round, assistant.getText());
                steps.add(thought);
                listener.onStep(thought);
            }

            messages.add(assistant);
            List<ToolResponseMessage.ToolResponse> toolResponses = new ArrayList<>();

            for (AssistantMessage.ToolCall toolCall : assistant.getToolCalls()) {
                log.info("Round {} tool call: {} args={}", round, toolCall.name(), toolCall.arguments());
                listener.onToolCallStart(round, toolCall.name(), toolCall.arguments());
                AgentTool.ToolOutput output = toolRegistry.dispatch(toolCall.name(), toolCall.arguments());
                AgentStep step = AgentStep.toolCall(round, toolCall.name(), toolCall.arguments(),
                        output.content(), output.error());
                steps.add(step);
                listener.onStep(step);
                // What is fed back to the model must be valid JSON (the Gemini adapter parses responseData into a
                // functionResponse object); the trace and SSE still record the original text
                toolResponses.add(new ToolResponseMessage.ToolResponse(
                        toolCall.id(), toolCall.name(), toModelPayload(output.content(), objectMapper)));

                if ("execute_sql".equals(toolCall.name())) {
                    if (output.error()) {
                        consecutiveSqlFailures++;
                    } else {
                        consecutiveSqlFailures = 0;
                        lastSql = extractSql(toolCall.arguments());
                        lastQueryResult = output.content();
                    }
                } else if ("render_chart".equals(toolCall.name()) && !output.error()) {
                    lastChartOption = output.content();
                }
            }
            messages.add(ToolResponseMessage.builder().responses(toolResponses).build());

            // Search-loop guardrail: several rounds of schema_search without SQL -> nudge once to use the schema already found
            boolean searchOnly = assistant.getToolCalls().stream().allMatch(tc -> "schema_search".equals(tc.name()));
            searchOnlyRounds = searchOnly ? searchOnlyRounds + 1 : 0;
            if (!searchReminderSent && searchOnlyRounds >= SEARCH_LOOP_THRESHOLD) {
                searchReminderSent = true;
                log.info("{} rounds of schema_search without SQL; injecting search-loop reminder", searchOnlyRounds);
                AgentStep guardrail = AgentStep.guardrail(round, AgentPrompts.SEARCH_LOOP_REMINDER);
                steps.add(guardrail);
                listener.onStep(guardrail);
                messages.add(new UserMessage(AgentPrompts.SEARCH_LOOP_REMINDER));
            }

            if (consecutiveSqlFailures >= props.sql().maxRetries()) {
                log.warn("execute_sql failed {} times in a row, stopping", consecutiveSqlFailures);
                return new AgentResult(false,
                        "The query failed: SQL execution errored " + consecutiveSqlFailures
                                + " times in a row, so the agent stopped retrying. Try rephrasing the question.",
                        lastSql, lastQueryResult, lastChartOption, steps);
            }
        }

        log.warn("Reached the {}-round limit without converging", decision.maxRounds());
        return new AgentResult(false,
                "The analysis reached the maximum of " + decision.maxRounds()
                        + " reasoning rounds without a conclusion and was stopped. Try splitting the question into smaller parts.",
                lastSql, lastQueryResult, lastChartOption, steps);
    }

    /**
     * CHITCHAT short-circuit: greetings/meta questions skip the tool loop. One streamed call without tools using the
     * chit-chat prompt (reusing {@link #streamOneRound} so SSE behaves the same); the text is the final answer.
     * No retrieval, no Critic, no chart; always ends with success=true.
     */
    private AgentResult chitchat(String question, List<Message> history, List<Media> media,
                                 AgentEventListener listener, List<AgentStep> steps) {
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(AgentPrompts.withToday(AgentPrompts.chitchatPrompt(catalog))));
        messages.addAll(history);
        messages.add(buildUserMessage(question, media));
        // No tools: internalToolExecutionEnabled(false) only for consistency with the main loop (no toolCallbacks here)
        ToolCallingChatOptions options = ToolCallingChatOptions.builder()
                .internalToolExecutionEnabled(false)
                .build();
        AssistantMessage assistant = streamOneRound(messages, options, 1, listener);
        return new AgentResult(true, assistant.getText(), null, null, null, steps);
    }

    /** Builds a multimodal UserMessage (text + media) when images are attached, otherwise plain text */
    private static UserMessage buildUserMessage(String question, List<Media> media) {
        if (media == null || media.isEmpty()) {
            return new UserMessage(question);
        }
        return UserMessage.builder().text(question).media(media).build();
    }

    /**
     * Consumes one streamed model response and aggregates it into a complete AssistantMessage:
     * text deltas go to the listener immediately; tool-call chunks and Gemini thought signatures go to {@link ToolCallAggregator}
     * (supports both the OpenAI incremental protocol and Gemini's whole functionCall parts with empty ids).
     */
    private AssistantMessage streamOneRound(List<Message> messages, ToolCallingChatOptions options,
                                            int round, AgentEventListener listener) {
        ToolCallAggregator aggregator = new ToolCallAggregator(round);

        // toIterable consumes the Flux blocking: each delta is handled as it arrives, no reactive programming needed
        for (ChatResponse chunk : chatModel.stream(new Prompt(messages, options)).toIterable()) {
            if (chunk.getResults().isEmpty() || chunk.getResult().getOutput() == null) {
                continue;
            }
            String delta = aggregator.accept(chunk.getResult().getOutput());
            if (delta != null && !delta.isEmpty()) {
                listener.onTextDelta(round, delta);
            }
        }
        return aggregator.build(objectMapper);
    }

    /**
     * Whether a query result is "obviously chartable": 2–50 rows, each with a numeric column and a non-numeric
     * label column (the typical category/time + metric shape). A rough check; the model still decides.
     */
    private boolean looksChartable(String queryResultJson) {
        if (queryResultJson == null) {
            return false;
        }
        try {
            var root = objectMapper.readTree(queryResultJson);
            var rows = root.path("rows");
            int rowCount = root.path("rowCount").asInt(0);
            if (rowCount < 2 || rowCount > 50 || !rows.isArray() || rows.isEmpty()) {
                return false;
            }
            var first = rows.get(0);
            boolean hasNumeric = false;
            boolean hasLabel = false;
            var fields = first.fields();
            while (fields.hasNext()) {
                String v = fields.next().getValue().asText("");
                if (v.matches("-?\\d+(\\.\\d+)?")) {
                    hasNumeric = true;
                } else if (!v.isBlank()) {
                    hasLabel = true;
                }
            }
            return hasNumeric && hasLabel;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Tool result → payload fed back to the model. Spring AI 1.1.2's Gemini adapter parses responseData as JSON
     * (objects as-is, arrays/scalars wrapped as {"result": …}); plain text or Markdown throws "Failed to parse JSON" and kills the round.
     * Valid JSON (e.g. execute_sql results, render_chart options) passes through; anything else is encoded as a JSON string.
     */
    static String toModelPayload(String content, ObjectMapper objectMapper) {
        if (content == null) {
            return "\"\"";
        }
        try {
            objectMapper.readTree(content);
            String trimmed = content.trim();
            if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("\"")) {
                return content;
            }
        } catch (Exception ignored) {
            // Not JSON: fall through to string encoding
        }
        try {
            return objectMapper.writeValueAsString(content);
        } catch (Exception e) {
            return "\"\"";
        }
    }

    /** Extracts the sql field from tool arguments, for display only; parse failures do not affect the main flow */
    private String extractSql(String argumentsJson) {
        try {
            return objectMapper.readTree(argumentsJson).path("sql").asText(null);
        } catch (Exception e) {
            return null;
        }
    }
}
