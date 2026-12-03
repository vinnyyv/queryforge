package io.github.vinnyyv.queryforge.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.vinnyyv.queryforge.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs a SELECT on the read-only business database. Defences from the outside in:
 * 1. SqlGuard statement validation (lexical pre-scan + JSqlParser syntax tree: single SELECT only; no comments, stacked
 *    statements, INTO, locking reads, system schemas or dangerous functions), enforced by GuardedSqlExecutor right before execution
 * 2. The connection uses the agent_ro account with SELECT-only privileges and is marked read-only
 * 3. JdbcTemplate 10 s query timeout + row limit
 * Failures always return structured JSON: {"error": SQL_REJECTED|SQL_TIMEOUT|SQL_ERROR, "code", "message"};
 * database errors are sanitised (no account, host or JDBC URL) and returned to the model so it can fix the SQL.
 */
@Component
public class ExecuteSqlTool implements AgentTool {

    private static final Logger log = LoggerFactory.getLogger(ExecuteSqlTool.class);

    private final GuardedSqlExecutor executor;
    private final AgentProperties props;
    private final ObjectMapper objectMapper;

    public ExecuteSqlTool(GuardedSqlExecutor executor, AgentProperties props, ObjectMapper objectMapper) {
        this.executor = executor;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "execute_sql";
    }

    @Override
    public String description() {
        return "Run one read-only SELECT query on the e-commerce database (MySQL 8) and return the rows. "
                + "Only a single SELECT/WITH statement is allowed; any write is rejected. "
                + "At most " + props.sql().maxRows() + " rows are returned, so aggregate in SQL.";
    }

    @Override
    public String inputSchema() {
        return """
                {"type":"object","properties":{"sql":{"type":"string",
                "description":"A single SELECT statement (MySQL 8 dialect, no semicolons or comments)"}},
                "required":["sql"]}""";
    }

    @Override
    public ToolOutput execute(String argumentsJson) {
        String sql;
        try {
            JsonNode args = objectMapper.readTree(argumentsJson);
            sql = args.path("sql").asText(null);
        } catch (Exception e) {
            return error("SQL_REJECTED", "BAD_ARGUMENTS", "Tool arguments are not valid JSON; expected {\"sql\": \"SELECT ...\"}");
        }

        try {
            List<Map<String, Object>> rows = executor.query(sql);
            log.info("execute_sql ok: {} rows | {}", rows.size(), sql);
            return ToolOutput.ok(formatResult(rows));
        } catch (SqlRejectedException e) {
            log.warn("SQL rejected [{}]: {} | sql={}", e.code(), e.getMessage(), sql);
            return error("SQL_REJECTED", e.code(), "SQL rejected by validation: " + e.getMessage());
        } catch (QueryTimeoutException e) {
            log.warn("SQL timed out | sql={}", sql);
            return error("SQL_TIMEOUT", "QUERY_TIMEOUT", "The query exceeded " + props.sql().timeoutSeconds()
                    + " seconds and was cancelled. Narrow the time range, reduce joins, or aggregate before joining.");
        } catch (DataAccessException e) {
            // The (sanitised) error goes back to the model: this is the input for self-correction
            String message = GuardedSqlExecutor.sanitize(e.getMostSpecificCause().getMessage());
            log.warn("SQL execution failed: {}", message);
            return error("SQL_ERROR", "EXECUTION_FAILED", "SQL execution failed: " + message);
        }
    }

    private ToolOutput error(String error, String code, String message) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("error", error);
        body.put("code", code);
        body.put("message", message);
        try {
            return ToolOutput.fail(objectMapper.writeValueAsString(body));
        } catch (Exception e) {
            return ToolOutput.fail(message);
        }
    }

    private String formatResult(List<Map<String, Object>> rows) throws DataAccessException {
        int maxRows = props.sql().maxRows();
        boolean truncated = rows.size() > maxRows;
        if (truncated) {
            rows = rows.subList(0, maxRows);
        }
        // Convert every value to a string so dates/BigDecimal do not serialise in odd formats that confuse the model
        List<Map<String, String>> normalized = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, String> r = new LinkedHashMap<>();
            row.forEach((k, v) -> r.put(k, v == null ? null : String.valueOf(v)));
            normalized.add(r);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rowCount", normalized.size());
        result.put("truncated", truncated);
        result.put("rows", normalized);
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize the query result", e);
        }
    }
}
