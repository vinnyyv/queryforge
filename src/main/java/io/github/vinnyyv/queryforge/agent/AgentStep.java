package io.github.vinnyyv.queryforge.agent;

/**
 * One step of an execution trace: model text or a tool call.
 * Returned with the response and persisted for replay.
 *
 * @param round  ReAct round (starting at 1); the route step happens before the loop and is round 0
 * @param type   thought (model text) / tool_call / guardrail (rule reminder injected by the executor) /
 *               reflection (Critic verdict) / route (complexity tier chosen before the loop)
 * @param name   tool name, null for thoughts
 * @param input  tool arguments JSON, null for thoughts
 * @param output tool output or model text
 * @param error  whether the step failed (tool execution error)
 */
public record AgentStep(int round, String type, String name, String input, String output, boolean error) {

    public static AgentStep thought(int round, String text) {
        return new AgentStep(round, "thought", null, null, text, false);
    }

    public static AgentStep toolCall(int round, String name, String input, String output, boolean error) {
        return new AgentStep(round, "tool_call", name, input, output, error);
    }

    public static AgentStep guardrail(int round, String text) {
        return new AgentStep(round, "guardrail", null, null, text, false);
    }

    /** Critic step: the output records the verdict (approved, or revise with the reason) */
    public static AgentStep reflection(int round, String text) {
        return new AgentStep(round, "reflection", null, null, text, false);
    }

    /** Complexity routing decision made by QuestionRouter before the loop (round 0); output records the tier and reason */
    public static AgentStep route(String text) {
        return new AgentStep(0, "route", null, null, text, false);
    }
}
