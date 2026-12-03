package io.github.vinnyyv.queryforge.agent;

/**
 * Question complexity tier, chosen by {@link QuestionRouter} before the ReAct loop; it decides the
 * execution strategy for this turn (tools or not / max rounds / Critic or not).
 * <ul>
 *   <li>{@link #CHITCHAT}: greetings and meta questions ("what can you do") unrelated to data:
 *       no tool loop, no retrieval, no Critic; one LLM call answers and steers back to data analysis.</li>
 *   <li>{@link #SIMPLE}: simple counts/details and <b>ambiguous-dimension questions</b> such as "city" or "weekend":
 *       tools with fewer rounds and <b>no Critic</b>. Skipping the Critic here is deliberate: evals showed it over-corrects
 *       questions with several valid readings and drags the agent into re-query loops until the round limit.</li>
 *   <li>{@link #COMPLEX}: questions with strict metric terms (sales/GMV/sell-through/refund rate/delivery rate/AOV…),
 *       where the definition matters: more rounds and the Critic on, which is where it pays off.</li>
 * </ul>
 */
public enum Tier {
    CHITCHAT,
    SIMPLE,
    COMPLEX
}
