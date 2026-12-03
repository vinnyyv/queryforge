package io.github.vinnyyv.queryforge.tool;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tool registry: exposes AgentTool definitions to the model (declaration only); execution is dispatched
 * explicitly by AgentExecutor to {@link AgentTool#execute}.
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool> tools = new LinkedHashMap<>();

    public ToolRegistry(List<AgentTool> toolList) {
        toolList.forEach(t -> tools.put(t.name(), t));
    }

    /** Tool definitions declared to the model. call() must never be invoked by the framework; if it is, that is a configuration error. */
    public List<ToolCallback> toolCallbacks() {
        return tools.values().stream().map(this::definitionOnly).toList();
    }

    public AgentTool.ToolOutput dispatch(String name, String argumentsJson) {
        AgentTool tool = tools.get(name);
        if (tool == null) {
            return AgentTool.ToolOutput.fail("Unknown tool: " + name + ". Available tools: " + tools.keySet());
        }
        return tool.execute(argumentsJson);
    }

    private ToolCallback definitionOnly(AgentTool tool) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder()
                        .name(tool.name())
                        .description(tool.description())
                        .inputSchema(tool.inputSchema())
                        .build();
            }

            @Override
            public String call(String toolInput) {
                throw new UnsupportedOperationException(
                        "Tools are dispatched by AgentExecutor and must not be executed by the framework: " + tool.name());
            }
        };
    }
}
