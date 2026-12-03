package io.github.vinnyyv.queryforge.config;

import io.github.vinnyyv.queryforge.rag.IntrospectedSchemaCatalog;
import io.github.vinnyyv.queryforge.rag.SchemaCatalog;
import io.github.vinnyyv.queryforge.tool.GuardedSqlExecutor;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Read-only business datasource: the database the agent queries (for example {@code sakila}).
 * <p>
 * Fully separate from the application datasource (used by JPA for conversation history and traces): it uses a
 * dedicated read-only account that only has SELECT on the business database, and the connection is marked
 * read-only. This is the second line of defence after SqlGuard.
 * <p>
 * The read-only JdbcTemplate is deliberately <b>not</b> a Spring bean. Only {@link GuardedSqlExecutor} (which always
 * runs SqlGuard right before execution) and the schema introspection at startup (fixed metadata queries) get it,
 * so no other code can reach the business database and bypass validation.
 */
@Configuration
public class BizDataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(BizDataSourceConfig.class);

    private JdbcTemplate readOnly;

    @Bean
    public GuardedSqlExecutor guardedSqlExecutor(AgentProperties props) {
        return new GuardedSqlExecutor(template(props));
    }

    /** The catalog is learned from the metadata of the business database through the read-only connection. */
    @Bean
    public SchemaCatalog schemaCatalog(AgentProperties props,
                                       @Value("${agent.schema.description:}") String description) {
        // Same read-only pool, but without the row cap (metadata of large schemas must not be truncated)
        JdbcTemplate jdbc = new JdbcTemplate(template(props).getDataSource());
        jdbc.setQueryTimeout(props.sql().timeoutSeconds());
        String database = jdbc.execute((ConnectionCallback<String>) c -> c.getCatalog());
        SchemaCatalog catalog = IntrospectedSchemaCatalog.load(jdbc, database, description);
        log.info("Schema catalog: {} for database '{}' ({} documents)", catalog.source(), database,
                catalog.documents().size());
        return catalog;
    }

    private synchronized JdbcTemplate template(AgentProperties props) {
        if (readOnly == null) {
            readOnly = readOnlyJdbcTemplate(props);
        }
        return readOnly;
    }

    /** Package-private for integration tests that prove the database itself rejects writes and enforces timeouts. */
    static JdbcTemplate readOnlyJdbcTemplate(AgentProperties props) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(props.bizDatasource().url());
        config.setUsername(props.bizDatasource().username());
        config.setPassword(props.bizDatasource().password());
        config.setReadOnly(true);
        config.setMaximumPoolSize(4);
        config.setPoolName("business-readonly");

        JdbcTemplate jdbcTemplate = new JdbcTemplate(new HikariDataSource(config));
        jdbcTemplate.setQueryTimeout(props.sql().timeoutSeconds());
        // Fetch one extra row so the tool can tell whether the result was truncated
        jdbcTemplate.setMaxRows(props.sql().maxRows() + 1);
        return jdbcTemplate;
    }
}
