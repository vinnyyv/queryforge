package io.github.vinnyyv.queryforge.tool;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The only way to run SQL on the business database: validation and execution live in the same method, right before execution.
 * <p>
 * The read-only JdbcTemplate is held only by this class (it is not a Spring bean), so no other code can reach the business
 * database and bypass {@link SqlGuard}. Database-side defences are unchanged: agent_ro read-only account, read-only connection,
 * query timeout (the driver sends KILL QUERY to the server) and a row limit.
 */
public class GuardedSqlExecutor {

    private final JdbcTemplate readOnlyJdbc;

    public GuardedSqlExecutor(JdbcTemplate readOnlyJdbc) {
        this.readOnlyJdbc = readOnlyJdbc;
    }

    /**
     * @throws SqlRejectedException when validation fails (the database is never reached)
     * @throws org.springframework.dao.DataAccessException when execution fails (including QueryTimeoutException)
     */
    public List<Map<String, Object>> query(String sql) {
        SqlGuard.validate(sql);
        return readOnlyJdbc.queryForList(sql);
    }

    // ---------- Error sanitising ----------

    private static final Pattern USER_AT_HOST = Pattern.compile("'[^']*'@'[^']*'");
    private static final Pattern JDBC_URL = Pattern.compile("jdbc:[a-z]+://\\S+", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOR_USER = Pattern.compile("(?i)for user\\s+\\S+");
    private static final Pattern HOST_PORT = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b");

    /**
     * Strips account names, hosts and JDBC URLs from database errors, keeping what helps the model fix its SQL (unknown column, syntax position).
     */
    public static String sanitize(String dbMessage) {
        if (dbMessage == null) {
            return "Database execution error";
        }
        String s = USER_AT_HOST.matcher(dbMessage).replaceAll("<user>");
        s = JDBC_URL.matcher(s).replaceAll("<jdbc-url>");
        s = FOR_USER.matcher(s).replaceAll("for user <user>");
        s = HOST_PORT.matcher(s).replaceAll("<host>");
        s = s.strip();
        return s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }
}
