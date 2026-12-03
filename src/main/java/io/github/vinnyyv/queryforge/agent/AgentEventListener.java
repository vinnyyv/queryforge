package io.github.vinnyyv.queryforge.agent;

/**
 * Real-time events from the ReAct loop, subscribed to by SSE streaming.
 * Synchronous: callbacks run on the agent thread, so implementations must return quickly and never throw
 * (throwing would abort the whole loop).
 */
public interface AgentEventListener {

    AgentEventListener NOOP = new AgentEventListener() {
    };

    /** Model text delta (source of the typing effect). The deltas of the last round form the final answer */
    default void onTextDelta(int round, String delta) {
    }

    /** A tool is about to run (tools can take seconds; the frontend shows a running state) */
    default void onToolCallStart(int round, String toolName, String argumentsJson) {
    }

    /** A step has finished (a thought is final / a tool has completed) */
    default void onStep(AgentStep step) {
    }
}
