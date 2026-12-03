package io.github.vinnyyv.queryforge.config;

import io.github.vinnyyv.queryforge.tool.GuardedSqlExecutor;
import io.github.vinnyyv.queryforge.tool.SqlRejectedException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Defence-in-depth verification against a real MySQL with the Sakila database, through the read-only account.
 * Skipped when BIZ_DB_PASSWORD is not set or MySQL is not reachable.
 * Connection settings come from the environment: DB_HOST, DB_PORT, BIZ_DB_USER, BIZ_DB_PASSWORD.
 * <p>
 * Two layers are tested separately: the application layer (GuardedSqlExecutor rejects or allows), and the database layer,
 * which must still refuse writes and kill long queries even if the application-layer validation were bypassed.
 */
@EnabledIf("mysqlUp")
class BizSqlSafetyIntegrationTest {

    private static final String HOST = env("DB_HOST", "localhost");
    private static final int PORT = Integer.parseInt(env("DB_PORT", "3307"));
    private static final String USER = env("BIZ_DB_USER", "agent_ro");
    private static final String PASSWORD = System.getenv("BIZ_DB_PASSWORD");

    private static JdbcTemplate raw;
    private static GuardedSqlExecutor guarded;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    static boolean mysqlUp() {
        if (PASSWORD == null || PASSWORD.isBlank()) {
            return false;
        }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(HOST, PORT), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @BeforeAll
    static void setUp() {
        AgentProperties props = new AgentProperties(10,
                new AgentProperties.Sql(3, 10, 200),
                new AgentProperties.BizDatasource(
                        "jdbc:mysql://" + HOST + ":" + PORT + "/sakila?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
                        USER, PASSWORD),
                new AgentProperties.Rag("localhost", 6380, 8, 20),
                new AgentProperties.Memory(20),
                new AgentProperties.Reflect(true, 1),
                new AgentProperties.Router(true, 7, 10));
        raw = BizDataSourceConfig.readOnlyJdbcTemplate(props);
        guarded = new GuardedSqlExecutor(raw);
    }

    @AfterAll
    static void tearDown() throws Exception {
        if (raw != null && raw.getDataSource() instanceof AutoCloseable c) {
            c.close();
        }
    }

    // ---------- Application layer ----------

    @Test
    void allowsRealAnalyticalQueriesWithCteJoinAndUnion() {
        List<Map<String, Object>> rows = guarded.query("""
                WITH t AS (SELECT r.customer_id, COUNT(*) c FROM rental r GROUP BY r.customer_id)
                SELECT co.country, SUM(t.c) AS n
                FROM t JOIN customer cu ON cu.customer_id = t.customer_id
                       JOIN address a ON a.address_id = cu.address_id
                       JOIN city ci ON ci.city_id = a.city_id
                       JOIN country co ON co.country_id = ci.country_id
                GROUP BY co.country
                UNION ALL SELECT 'total', COUNT(*) FROM rental""");
        assertThat(rows).isNotEmpty();
    }

    @Test
    void rowLimitIsEnforcedByTheDriver() {
        List<Map<String, Object>> rows = guarded.query("SELECT rental_id FROM rental");
        assertThat(rows).hasSize(201); // maxRows = 200 + 1 (one extra row to detect truncation)
    }

    @Test
    void guardRejectsWritesBeforeTouchingTheDatabase() {
        assertThatThrownBy(() -> guarded.query("UPDATE film SET rental_rate = 0"))
                .isInstanceOf(SqlRejectedException.class);
        assertThatThrownBy(() -> guarded.query("SELECT * FROM mysql.user"))
                .isInstanceOf(SqlRejectedException.class);
    }

    // ---------- Database layer (simulating a bypassed application-layer validation) ----------

    @Test
    void databaseRejectsWritesEvenIfGuardIsBypassed() {
        Object before = raw.queryForObject("SELECT rental_rate FROM film ORDER BY film_id LIMIT 1", Object.class);
        assertThatThrownBy(() -> raw.update("UPDATE film SET rental_rate = 0 WHERE film_id = (SELECT 1)"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> raw.execute("CREATE TABLE evil_probe (id INT)"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> raw.execute("DELETE FROM rental WHERE rental_id < 0"))
                .isInstanceOf(DataAccessException.class);
        Object after = raw.queryForObject("SELECT rental_rate FROM film ORDER BY film_id LIMIT 1", Object.class);
        assertThat(after).isEqualTo(before);
    }

    @Test
    void databaseDeniesSystemSchemasEvenIfGuardIsBypassed() {
        assertThatThrownBy(() -> raw.queryForList("SELECT user, authentication_string FROM mysql.user"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void connectionIsReadOnly() {
        Integer ro = raw.queryForObject("SELECT @@session.transaction_read_only", Integer.class);
        assertThat(ro).isEqualTo(1);
    }

    @Test
    void longRunningQueryIsKilledByTimeout() {
        long start = System.currentTimeMillis();
        // The guard would reject SLEEP; this goes straight to the driver to verify its 10 s timeout
        // (after the timeout the driver sends KILL QUERY to the server)
        assertThatThrownBy(() -> raw.queryForList("SELECT SLEEP(30)"))
                .isInstanceOf(QueryTimeoutException.class);
        assertThat(System.currentTimeMillis() - start).isBetween(9_000L, 15_000L);
    }
}
