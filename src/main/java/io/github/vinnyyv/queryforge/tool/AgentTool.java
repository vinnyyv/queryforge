package io.github.vinnyyv.queryforge.tool;

/**
 * Common abstraction for agent tools. AgentExecutor parses tool calls and dispatches them by hand;
 * Spring AI's automatic tool execution is not used (a deliberate design choice in this project).
 */
public interface AgentTool {

    String name();

    String description();

    /** JSON Schema of the arguments, declared to the model */
    String inputSchema();

    /**
     * Runs the tool. Implementations must catch business exceptions and return them as error output;
     * the error text goes back to the model so it can correct itself.
     */
    ToolOutput execute(String argumentsJson);

    record ToolOutput(String content, boolean error) {

        public static ToolOutput ok(String content) {
            return new ToolOutput(content, false);
        }

        public static ToolOutput fail(String message) {
            return new ToolOutput(message, true);
        }
    }
}
