package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Semantic reviewer (Critic / Reflexion): before converging, an independent LLM call reviews "question + SQL + result +
 * draft answer" and judges whether the result actually answers the question in <b>business terms</b>.
 * <p>
 * It covers the blind spot of SQL self-correction: that only fixes errors that throw (syntax, unknown columns),
 * while SQL that runs but uses the wrong definition (sales from total_amount, a missing valid-order filter, mixed-up status values)
 * raises no error and is still wrong. The Critic catches these silent semantic errors; "revise" sends the loop back.
 * <p>
 * A separate ChatModel call without tools or streaming; parse failures or call errors always fail open (pass),
 * preferring a missed catch over rejecting a correct result or blocking the main flow.
 */
@Component
public class Critic {

    private static final Logger log = LoggerFactory.getLogger(Critic.class);
    private static final int RESULT_MAX_CHARS = 3000; // truncation limit for the query result given to the reviewer

    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;

    private final String systemPrompt;

    @org.springframework.beans.factory.annotation.Autowired
    public Critic(ChatModel chatModel, ObjectMapper objectMapper, io.github.vinnyyv.queryforge.rag.SchemaCatalog catalog) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.systemPrompt = AgentPrompts.criticPrompt(catalog);
    }

    /** @param pass true = approved, false = revise; issue is the reason (null when approved) */
    public record Critique(boolean pass, String issue) {
    }

    public Critique review(String question, String sql, String resultJson, String draftAnswer) {
        String result = resultJson == null ? "(no query result)"
                : resultJson.length() > RESULT_MAX_CHARS ? resultJson.substring(0, RESULT_MAX_CHARS) + "…(truncated)" : resultJson;
        String user = "[QUESTION]\n" + question
                + "\n\n[SQL]\n" + (sql == null ? "(none)" : sql)
                + "\n\n[QUERY RESULT]\n" + result
                + "\n\n[DRAFT ANSWER]\n" + draftAnswer;
        try {
            var response = chatModel.call(new Prompt(List.of(
                    new SystemMessage(systemPrompt),
                    new UserMessage(user))));
            String text = response.getResult().getOutput().getText();
            return parse(text);
        } catch (Exception e) {
            log.warn("Critic call failed, passing: {}", e.getMessage());
            return new Critique(true, null);
        }
    }

    /** Lenient parsing: strip ```json fences, take the first {...}; anything unparseable or not "revise" passes (fail-open) */
    private Critique parse(String text) {
        if (text == null || text.isBlank()) {
            return new Critique(true, null);
        }
        String json = text.trim();
        int lb = json.indexOf('{');
        int rb = json.lastIndexOf('}');
        if (lb < 0 || rb <= lb) {
            log.warn("Critic output is not JSON, passing: {}", text);
            return new Critique(true, null);
        }
        try {
            JsonNode node = objectMapper.readTree(json.substring(lb, rb + 1));
            String verdict = node.path("verdict").asText("pass").trim().toLowerCase();
            String issue = node.path("issue").asText("").trim();
            boolean revise = verdict.startsWith("revise") && !issue.isEmpty();
            return new Critique(!revise, revise ? issue : null);
        } catch (Exception e) {
            log.warn("Failed to parse Critic JSON, passing: {}", text);
            return new Critique(true, null);
        }
    }
}
