package io.github.vinnyyv.queryforge.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.vinnyyv.queryforge.config.AgentProperties;
import io.github.vinnyyv.queryforge.rag.HybridSchemaRetriever;
import io.github.vinnyyv.queryforge.rag.SchemaCatalog;
import io.github.vinnyyv.queryforge.rag.SchemaModel.Col;
import io.github.vinnyyv.queryforge.rag.SchemaModel.DimValue;
import io.github.vinnyyv.queryforge.rag.SchemaModel.SchemaDoc;
import io.github.vinnyyv.queryforge.rag.SchemaModel.Tbl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Schema-linking tool: turns a natural-language question into structured context about which tables, columns,
 * values and business definitions to use, for the model to write SQL from. Compared with "retrieve tables and paste DDL",
 * it does three things:
 * <ol>
 *   <li>Hybrid retrieval ({@link HybridSchemaRetriever}: dense vectors + lexical, fused with RRF) finds relevant tables/columns/values/definitions;</li>
 *   <li>Deterministic entity linking: known values mentioned in the question (carriers, categories, ratings…) map straight to their column;</li>
 *   <li>Structured output: matched tables are rendered as full column lists (types, comments, foreign keys), plus value mappings
 *       and business definitions, instead of dumping the whole database DDL on the model.</li>
 * </ol>
 */
@Component
@Order(1) // registered before execute_sql, matching the prompt's "search first, then query"
public class SchemaSearchTool implements AgentTool {

    private static final Logger log = LoggerFactory.getLogger(SchemaSearchTool.class);
    private static final int MAX_TABLES = 6; // max tables rendered, to bound the context size

    private final HybridSchemaRetriever retriever;
    private final AgentProperties props;
    private final ObjectMapper objectMapper;
    private final SchemaCatalog catalog;

    public SchemaSearchTool(HybridSchemaRetriever retriever, AgentProperties props, ObjectMapper objectMapper,
                            SchemaCatalog catalog) {
        this.retriever = retriever;
        this.props = props;
        this.objectMapper = objectMapper;
        this.catalog = catalog;
    }

    @Override
    public String name() {
        return "schema_search";
    }

    @Override
    public String description() {
        return "Schema linking for a natural-language question: returns the most relevant table structures "
                + "(columns, types, comments, foreign keys), value mappings from entities to columns, and business "
                + "definitions. Call it before writing SQL; never guess table or column names. The database is "
                + catalog.domainDescription() + ". " + catalog.searchHint();
    }

    @Override
    public String inputSchema() {
        return """
                {"type":"object","properties":{"query":{"type":"string",
                "description":"Search text with the business objects, metrics, entities and likely table/column names"}},
                "required":["query"]}""";
    }

    @Override
    public ToolOutput execute(String argumentsJson) {
        String query;
        try {
            JsonNode args = objectMapper.readTree(argumentsJson);
            query = args.path("query").asText(null);
        } catch (Exception e) {
            return ToolOutput.fail("Tool arguments are not valid JSON: " + e.getMessage());
        }
        if (query == null || query.isBlank()) {
            return ToolOutput.fail("query must not be empty");
        }

        List<SchemaDoc> hits;
        try {
            hits = retriever.retrieve(query, props.rag().topK());
        } catch (Exception e) {
            log.warn("Schema search failed: {}", e.getMessage());
            return ToolOutput.fail("Schema search failed: " + e.getMessage());
        }
        if (hits.isEmpty()) {
            return ToolOutput.fail("No relevant tables found. Rephrase with the business objects involved and likely table names. " + catalog.searchHint());
        }

        // Deterministic entity linking: known values mentioned in the question → column
        List<ValueLink> valueLinks = linkValues(query);

        // Relevant tables = tables from entity links + tables of the retrieved table/column/value docs (deduplicated, capped)
        Set<String> relevantTables = new LinkedHashSet<>();
        for (ValueLink vl : valueLinks) {
            relevantTables.add(tableOf(vl.column()));
        }
        for (SchemaDoc d : hits) {
            if (!d.table().isBlank()) {
                relevantTables.add(d.table());
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("## Relevant tables in database `" + catalog.databaseName() + "` (write SQL strictly from these; unlisted "
                + "columns do not exist; descriptions are in " + catalog.descriptionLanguage() + ")\n");
        int rendered = 0;
        for (String tableName : relevantTables) {
            if (rendered >= MAX_TABLES) {
                break;
            }
            catalog.table(tableName).ifPresent(t -> sb.append(renderTable(t)));
            rendered++;
        }

        // Value mappings: explicit hits first, then retrieved value documents
        List<String> valueLines = new ArrayList<>();
        Set<String> mappedColumns = new LinkedHashSet<>();
        for (ValueLink vl : valueLinks) {
            valueLines.add("- \"" + vl.value() + "\" → " + vl.column() + " (" + vl.dimName() + ")");
            mappedColumns.add(vl.column());
        }
        for (SchemaDoc d : hits) {
            if ("value".equals(d.type()) && !mappedColumns.contains(d.name())) {
                findDim(d.name()).ifPresent(dv -> valueLines.add(
                        "- " + dv.dimName() + " → " + dv.column() + " (values: " + String.join("/", dv.values()) + ")"));
                mappedColumns.add(d.name());
            }
        }
        if (!valueLines.isEmpty()) {
            sb.append("\n## Value mappings (entity → column)\n").append(String.join("\n", valueLines)).append("\n");
        }

        // Relevant business definitions
        List<String> termTexts = hits.stream().filter(d -> "term".equals(d.type())).map(SchemaDoc::text).toList();
        if (!termTexts.isEmpty()) {
            sb.append("\n## Business definitions\n").append(String.join("\n\n", termTexts)).append("\n");
        }

        log.info("schema_search: query=\"{}\" tables={} entity links={}",
                query, relevantTables.stream().limit(MAX_TABLES).toList(),
                valueLinks.stream().map(ValueLink::value).toList());
        return ToolOutput.ok(sb.toString().strip());
    }

    /** Renders a matched table as a full column list */
    private static String renderTable(Tbl t) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n### ").append(t.name()).append(" (").append(t.kind()).append(")")
                .append(t.purpose().isBlank() ? "" : " — " + t.purpose()).append("\n");
        for (Col col : t.cols()) {
            sb.append("- ").append(col.name()).append(" ").append(col.type())
                    .append(col.comment().isBlank() ? "" : ": " + col.comment()).append("\n");
        }
        return sb.toString();
    }

    /** Scans the question for known values for deterministic entity linking (substring match) */
    private List<ValueLink> linkValues(String query) {
        String q = query.toLowerCase();
        // One entry per column so a column with many matching values does not flood the output; keep the first hit
        Map<String, ValueLink> byColumn = new LinkedHashMap<>();
        for (DimValue dv : catalog.dimValues()) {
            for (String v : dv.values()) {
                if (v.length() >= 2 && q.contains(v.toLowerCase()) && !byColumn.containsKey(dv.column())) {
                    byColumn.put(dv.column(), new ValueLink(v, dv.column(), dv.dimName()));
                }
            }
        }
        return new ArrayList<>(byColumn.values());
    }

    private java.util.Optional<DimValue> findDim(String column) {
        return catalog.dimValues().stream().filter(dv -> dv.column().equals(column)).findFirst();
    }

    private static String tableOf(String column) {
        int dot = column.indexOf('.');
        return dot > 0 ? column.substring(0, dot) : column;
    }

    private record ValueLink(String value, String column, String dimName) {
    }
}
