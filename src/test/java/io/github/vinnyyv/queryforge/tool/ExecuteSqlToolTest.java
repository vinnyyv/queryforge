package io.github.vinnyyv.queryforge.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.vinnyyv.queryforge.config.AgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Structured error output of execute_sql and the "validation happens before execution" ordering (JdbcTemplate is a mock, no database needed) */
class ExecuteSqlToolTest {

    private final ObjectMapper om = new ObjectMapper();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ExecuteSqlTool tool = new ExecuteSqlTool(new GuardedSqlExecutor(jdbc), props(), om);

    private static AgentProperties props() {
        return new AgentProperties(10,
                new AgentProperties.Sql(3, 10, 200),
                new AgentProperties.BizDatasource("url", "u", "p"),
                new AgentProperties.Rag("localhost", 6380, 8, 20),
                new AgentProperties.Memory(20),
                new AgentProperties.Reflect(true, 1),
                new AgentProperties.Router(true, 7, 10));
    }

    private JsonNode run(String sql) throws Exception {
        AgentTool.ToolOutput out = tool.execute(om.writeValueAsString(Map.of("sql", sql)));
        assertThat(out.error()).isTrue();
        return om.readTree(out.content());
    }

    @Test
    void rejectedSqlNeverReachesTheDatabase() throws Exception {
        JsonNode err = run("DELETE FROM orders");
        assertThat(err.path("error").asText()).isEqualTo("SQL_REJECTED");
        assertThat(err.path("code").asText()).isEqualTo("NOT_SELECT");
        verify(jdbc, never()).queryForList(anyString());
    }

    @Test
    void timeoutIsReportedAsStructuredError() throws Exception {
        when(jdbc.queryForList(anyString())).thenThrow(new QueryTimeoutException("Statement cancelled due to timeout"));
        JsonNode err = run("SELECT * FROM orders");
        assertThat(err.path("error").asText()).isEqualTo("SQL_TIMEOUT");
        assertThat(err.path("message").asText()).contains("10 seconds");
    }

    @Test
    void executionErrorIsSanitizedButKeepsUsefulDetail() throws Exception {
        when(jdbc.queryForList(anyString())).thenThrow(new BadSqlGrammarException("q", "SELECT nope FROM orders",
                new SQLException("Unknown column 'nope' in 'field list'")));
        JsonNode err = run("SELECT nope FROM orders");
        assertThat(err.path("error").asText()).isEqualTo("SQL_ERROR");
        assertThat(err.path("message").asText()).contains("Unknown column 'nope'");
    }

    @Test
    void accessDeniedErrorDoesNotLeakAccountOrHost() throws Exception {
        when(jdbc.queryForList(anyString())).thenThrow(new DataAccessResourceFailureException("x",
                new SQLException("SELECT command denied to user 'agent_ro'@'172.18.0.1' for table 'secret'")));
        JsonNode err = run("SELECT * FROM secret");
        assertThat(err.path("message").asText()).doesNotContain("agent_ro", "172.18.0.1").contains("<user>");
    }

    @Test
    void badArgumentsAreStructured() throws Exception {
        AgentTool.ToolOutput out = tool.execute("not json");
        assertThat(out.error()).isTrue();
        assertThat(om.readTree(out.content()).path("code").asText()).isEqualTo("BAD_ARGUMENTS");
    }

    @Test
    void successfulQueryIsTruncatedAt200Rows() throws Exception {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 201; i++) {
            rows.add(Map.of("id", i));
        }
        when(jdbc.queryForList(anyString())).thenReturn(rows);
        AgentTool.ToolOutput out = tool.execute(om.writeValueAsString(Map.of("sql", "SELECT id FROM orders")));
        assertThat(out.error()).isFalse();
        JsonNode ok = om.readTree(out.content());
        assertThat(ok.path("rowCount").asInt()).isEqualTo(200);
        assertThat(ok.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void sanitizeStripsJdbcUrlsAndHosts() {
        String s = GuardedSqlExecutor.sanitize(
                "Communications link failure to jdbc:mysql://10.0.0.5:3307/sakila?user=agent_ro, Access denied for user 'agent_ro'@'localhost'");
        assertThat(s).doesNotContain("jdbc:mysql", "10.0.0.5", "agent_ro");
    }
}
