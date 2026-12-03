package io.github.vinnyyv.queryforge.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Turns the model's chart intent (type + title + categories + series) into an ECharts option JSON.
 * The option is built deterministically on the server and the model only supplies data, which avoids format errors from
 * hand-written options and keeps colours and axes consistent. Validation errors go back to the model so it can fix them.
 */
@Component
public class RenderChartTool implements AgentTool {

    /**
     * Categorical palette (assigned in a fixed order, never cycled): adjacent pairs have been checked for colour-vision-deficiency
     * separability, so the order is the safety mechanism; do not reorder. Taken from a validated default data-viz palette.
     */
    private static final List<String> CATEGORICAL_COLORS = List.of(
            "#2a78d6", "#1baf7a", "#eda100", "#008300",
            "#4a3aa7", "#e34948", "#e87ba4", "#eb6834");

    private static final String INK_PRIMARY = "#0b0b0b";
    private static final String INK_SECONDARY = "#52514e";
    private static final String INK_MUTED = "#898781";
    private static final String GRIDLINE = "#e1e0d9";
    private static final String AXIS_LINE = "#c3c2b7";
    private static final String SURFACE = "#fcfcfb";

    private final ObjectMapper objectMapper;

    public RenderChartTool(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "render_chart";
    }

    @Override
    public String description() {
        return "Build an ECharts chart from query results. chartType: bar for comparisons/rankings, line for time "
                + "trends, pie for composition (single series, at most 8 categories). Data must come from the real "
                + "execute_sql result, never invented. Use an English title and series name. After it succeeds, do not "
                + "describe the chart configuration; just give the written answer.";
    }

    @Override
    public String inputSchema() {
        return """
                {"type":"object","properties":{
                "chartType":{"type":"string","enum":["bar","line","pie"],"description":"Chart type"},
                "title":{"type":"string","description":"Chart title in English (include the time range)"},
                "categories":{"type":"array","items":{"type":"string"},"description":"Category axis: category names, dates, cities, etc. (keep data values as returned)"},
                "series":{"type":"array","items":{"type":"object","properties":{
                "name":{"type":"string","description":"Series name in English, e.g. Sales (CNY)"},
                "data":{"type":"array","items":{"type":"number"},"description":"Values, one per category"}},
                "required":["name","data"]},"description":"Data series, usually one"}},
                "required":["chartType","title","categories","series"]}""";
    }

    @Override
    public ToolOutput execute(String argumentsJson) {
        JsonNode args;
        try {
            args = objectMapper.readTree(argumentsJson);
        } catch (Exception e) {
            return ToolOutput.fail("Tool arguments are not valid JSON: " + e.getMessage());
        }

        String chartType = args.path("chartType").asText("");
        String title = args.path("title").asText("");
        JsonNode categories = args.path("categories");
        JsonNode series = args.path("series");

        String problem = validate(chartType, categories, series);
        if (problem != null) {
            return ToolOutput.fail("Invalid chart arguments: " + problem);
        }

        ObjectNode option = switch (chartType) {
            case "pie" -> buildPieOption(title, categories, series.get(0));
            default -> buildAxisOption(chartType, title, categories, series);
        };
        try {
            return ToolOutput.ok(objectMapper.writeValueAsString(option));
        } catch (Exception e) {
            return ToolOutput.fail("Failed to serialize the chart option: " + e.getMessage());
        }
    }

    private String validate(String chartType, JsonNode categories, JsonNode series) {
        if (!List.of("bar", "line", "pie").contains(chartType)) {
            return "chartType must be bar/line/pie, got: " + chartType;
        }
        if (!categories.isArray() || categories.isEmpty()) {
            return "categories must be a non-empty array";
        }
        if (!series.isArray() || series.isEmpty()) {
            return "series must be a non-empty array";
        }
        if (series.size() > CATEGORICAL_COLORS.size()) {
            return "at most " + CATEGORICAL_COLORS.size() + " series are allowed";
        }
        for (JsonNode s : series) {
            if (!s.path("data").isArray() || s.path("data").size() != categories.size()) {
                return "series \"" + s.path("name").asText() + "\" must have one value per category";
            }
        }
        if ("pie".equals(chartType)) {
            if (series.size() != 1) {
                return "pie charts support a single series only";
            }
            if (categories.size() > CATEGORICAL_COLORS.size()) {
                return "pie charts allow at most " + CATEGORICAL_COLORS.size() + " categories; use bar for more";
            }
        }
        return null;
    }

    /** Cartesian option shared by bar and line */
    private ObjectNode buildAxisOption(String chartType, String title, JsonNode categories, JsonNode series) {
        ObjectNode option = baseOption(title);

        ObjectNode tooltip = option.putObject("tooltip");
        tooltip.put("trigger", "axis");
        tooltip.putObject("axisPointer").put("type", "bar".equals(chartType) ? "shadow" : "line");

        boolean multiSeries = series.size() >= 2;
        if (multiSeries) {
            ObjectNode legend = option.putObject("legend");
            legend.put("top", 4).put("right", 8);
            legend.putObject("textStyle").put("color", INK_SECONDARY);
        }

        ObjectNode grid = option.putObject("grid");
        grid.put("left", 8).put("right", 16).put("top", multiSeries ? 56 : 44).put("bottom", 8)
                .put("containLabel", true);

        ObjectNode xAxis = option.putObject("xAxis");
        xAxis.put("type", "category");
        xAxis.set("data", categories.deepCopy());
        xAxis.putObject("axisLine").putObject("lineStyle").put("color", AXIS_LINE);
        xAxis.putObject("axisTick").put("show", false);
        xAxis.putObject("axisLabel").put("color", INK_MUTED).put("interval", 0).put("rotate",
                categories.size() > 6 ? 30 : 0);

        ObjectNode yAxis = option.putObject("yAxis");
        yAxis.put("type", "value");
        yAxis.putObject("splitLine").putObject("lineStyle").put("color", GRIDLINE);
        yAxis.putObject("axisLabel").put("color", INK_MUTED);

        ArrayNode seriesNode = option.putArray("series");
        for (JsonNode s : series) {
            ObjectNode one = seriesNode.addObject();
            one.put("name", s.path("name").asText());
            one.put("type", chartType);
            one.set("data", s.path("data").deepCopy());
            if ("bar".equals(chartType)) {
                one.put("barMaxWidth", 40);
                // 4px rounded corners on the data end, square on the baseline end
                one.putObject("itemStyle").putArray("borderRadius").add(4).add(4).add(0).add(0);
            } else {
                one.putObject("lineStyle").put("width", 2);
                one.put("symbolSize", 8);
            }
        }
        return option;
    }

    private ObjectNode buildPieOption(String title, JsonNode categories, JsonNode single) {
        ObjectNode option = baseOption(title);
        option.putObject("tooltip").put("trigger", "item");

        ArrayNode seriesNode = option.putArray("series");
        ObjectNode pie = seriesNode.addObject();
        pie.put("name", single.path("name").asText());
        pie.put("type", "pie");
        pie.putArray("radius").add("40%").add("68%");
        pie.putArray("center").add("50%").add("56%");
        // 2px background-coloured gap between slices
        pie.putObject("itemStyle").put("borderColor", SURFACE).put("borderWidth", 2);
        ObjectNode label = pie.putObject("label");
        label.put("color", INK_SECONDARY).put("formatter", "{b} {d}%");

        ArrayNode data = pie.putArray("data");
        for (int i = 0; i < categories.size(); i++) {
            data.addObject()
                    .put("name", categories.get(i).asText())
                    .set("value", single.path("data").get(i).deepCopy());
        }
        return option;
    }

    private ObjectNode baseOption(String title) {
        ObjectNode option = objectMapper.createObjectNode();
        ArrayNode color = option.putArray("color");
        CATEGORICAL_COLORS.forEach(color::add);
        ObjectNode titleNode = option.putObject("title");
        titleNode.put("text", title).put("left", 8).put("top", 4);
        titleNode.putObject("textStyle").put("color", INK_PRIMARY).put("fontSize", 14).put("fontWeight", 600);
        return option;
    }
}
