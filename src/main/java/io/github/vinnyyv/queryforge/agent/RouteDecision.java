package io.github.vinnyyv.queryforge.agent;

/**
 * Routing decision: the execution strategy {@link QuestionRouter} picks for a question,
 * used by {@link AgentExecutor} to run this turn.
 *
 * @param tier           complexity tier
 * @param usesTools      whether to enter the tool loop (false for CHITCHAT: one direct LLM answer)
 * @param reflectEnabled whether the Critic reviews before converging (COMPLEX only)
 * @param maxRounds      max ReAct rounds for this turn (0 for CHITCHAT)
 * @param reason         why (the matched term/signal), written to the trace to explain the routing
 */
public record RouteDecision(Tier tier, boolean usesTools, boolean reflectEnabled, int maxRounds, String reason) {

    /** Display text of the route step in the trace */
    public String describe() {
        return "Route: " + tier
                + " (tools=" + usesTools + ", critic=" + reflectEnabled + ", maxRounds=" + maxRounds + ")\n"
                + "Reason: " + reason;
    }
}
