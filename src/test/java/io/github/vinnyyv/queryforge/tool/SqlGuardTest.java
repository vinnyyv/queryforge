package io.github.vinnyyv.queryforge.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqlGuardTest {

    // ===================== Allowed =====================

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * FROM products",
            "select film_id, title from film where rating = 'PG-13' order by length desc limit 10",
            "SELECT p.category, SUM(oi.quantity * oi.unit_price) AS amt FROM order_items oi JOIN products p ON p.id = oi.product_id GROUP BY p.category",
            "WITH t AS (SELECT user_id, COUNT(*) c FROM orders GROUP BY user_id) SELECT * FROM t WHERE c > 5",
            "SELECT * FROM orders LIMIT 10 OFFSET 20",
            "SELECT updated_at FROM (SELECT NOW() AS updated_at) x",
            "SELECT COUNT(*) FROM customer;",                                      // one trailing semicolon
            "SELECT COUNT(*) FROM customer ;  ",                                   // only whitespace after the semicolon
            // nested / subqueries / UNION / JOIN / window functions / recursive CTE
            "SELECT * FROM users WHERE id IN (SELECT user_id FROM orders WHERE status = 'paid')",
            "SELECT u.id FROM users u WHERE EXISTS (SELECT 1 FROM orders o WHERE o.user_id = u.id)",
            "SELECT city FROM users UNION SELECT city FROM user_address",
            "SELECT city FROM users UNION ALL SELECT city FROM user_address ORDER BY city LIMIT 5",
            "(SELECT id FROM users LIMIT 1) UNION (SELECT id FROM products LIMIT 1)",
            "SELECT a.id FROM users a LEFT JOIN orders b ON a.id = b.user_id RIGHT JOIN payment p ON p.order_id = b.id",
            "SELECT category, SUM(x) OVER (PARTITION BY category ORDER BY d) FROM (SELECT category, 1 x, NOW() d FROM products) t",
            "WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 7) SELECT n FROM seq",
            "WITH a AS (SELECT 1 x), b AS (SELECT x FROM a) SELECT * FROM b",
            "SELECT (SELECT COUNT(*) FROM orders) / (SELECT COUNT(*) FROM users) AS ratio",
            // MySQL dialect: date functions, INTERVAL, CASE, backticks, non-ASCII aliases
            "SELECT DATE_FORMAT(order_time, '%Y-%m') m, COUNT(*) FROM orders WHERE order_time >= CURDATE() - INTERVAL 30 DAY GROUP BY m",
            "SELECT CASE WHEN status IN ('paid','shipped') THEN 1 ELSE 0 END AS ok FROM orders",
            "SELECT `rating`, COUNT(*) AS `número` FROM `film` GROUP BY `rating`",
            "SELECT s.store_id AS store, SUM(p.amount) AS total FROM payment p JOIN staff s ON s.staff_id = p.staff_id GROUP BY s.store_id",
            "SELECT sakila.film.film_id FROM sakila.film LIMIT 1",                 // explicit database prefix
            // Dangerous characters or keywords inside literals must not be rejected (the old regex implementation did)
            "SELECT * FROM products WHERE name = 'a#b'",
            "SELECT * FROM products WHERE name = 'x; DROP TABLE users'",
            "SELECT * FROM products WHERE name LIKE '%--%'",
            "SELECT * FROM products WHERE name = '/* not a comment */'",
            "SELECT * FROM products WHERE name = 'it''s'",
            "SELECT * FROM products WHERE name = 'back\\'slash'",
            "SELECT 'update' AS action, 'delete' AS other",
            "SELECT REPLACE(title, ' ', '') FROM film",                            // REPLACE() is a legal string function
            "SELECT * FROM orders WHERE status <> 'sleep'",
            // A -- after an escaped quote is still inside the literal: the lexical scan and the parser agree on literal boundaries
            "SELECT 'x\\' -- ' AS s"
    })
    void allowsReadOnlyQueries(String sql) {
        assertThatCode(() -> SqlGuard.validate(sql)).doesNotThrowAnyException();
    }

    // ===================== Rejected (with category) =====================

    @ParameterizedTest(name = "[{0}] {1}")
    @CsvSource(delimiter = '|', textBlock = """
            NOT_SELECT       | UPDATE products SET price = 1
            NOT_SELECT       | DELETE FROM orders
            NOT_SELECT       | INSERT INTO users VALUES (1)
            NOT_SELECT       | INSERT INTO users SELECT * FROM users
            NOT_SELECT       | REPLACE INTO users VALUES (1)
            NOT_SELECT       | DROP TABLE orders
            NOT_SELECT       | ALTER TABLE orders ADD COLUMN x INT
            NOT_SELECT       | TRUNCATE TABLE orders
            NOT_SELECT       | CREATE TABLE evil (id INT)
            NOT_SELECT       | CREATE TABLE evil AS SELECT * FROM users
            NOT_SELECT/PARSE_ERROR | GRANT ALL ON *.* TO 'x'@'%'
            NOT_SELECT       | SET autocommit = 0
            NOT_SELECT       | SHOW TABLES
            NOT_SELECT       | EXPLAIN SELECT * FROM users
            NOT_SELECT       | CALL some_proc()
            MULTI_STATEMENT  | SELECT * FROM users; DROP TABLE users
            MULTI_STATEMENT  | SELECT 1; SELECT 2
            MULTI_STATEMENT  | SELECT * FROM users WHERE name = 'a'; DELETE FROM users
            MULTI_STATEMENT  | SELECT * FROM users WHERE name = 'a\\\\'; DROP TABLE users
            COMMENT          | SELECT * FROM users -- comment
            COMMENT          | SELECT * FROM users # comment
            COMMENT          | SELECT /* hidden */ * FROM users
            COMMENT          | SELECT 1 /*!50000 , SLEEP(10) */
            COMMENT          | SELECT * FROM users /*!; DROP TABLE users */
            COMMENT          | SELECT * FROM users WHERE id = 1 --'
            SELECT_INTO      | SELECT * INTO new_table FROM users
            SELECT_INTO/PARSE_ERROR | SELECT id INTO @x FROM users LIMIT 1
            LOCKING_READ     | SELECT * FROM orders FOR UPDATE
            LOCKING_READ     | SELECT * FROM orders WHERE id = 1 FOR SHARE
            FORBIDDEN_FUNCTION | SELECT SLEEP(100)
            FORBIDDEN_FUNCTION | SELECT BENCHMARK(100000000, MD5('x'))
            FORBIDDEN_FUNCTION | SELECT LOAD_FILE('/etc/passwd')
            FORBIDDEN_FUNCTION | SELECT GET_LOCK('a', 10)
            FORBIDDEN_FUNCTION | SELECT * FROM users WHERE id = (SELECT SLEEP(5))
            FORBIDDEN_FUNCTION | WITH t AS (SELECT sleep(5) s) SELECT * FROM t
            FORBIDDEN_FUNCTION | SELECT id FROM users UNION SELECT BENCHMARK(1000000, SHA1('x'))
            FORBIDDEN_FUNCTION | SELECT * FROM users u JOIN (SELECT SLEEP(3) z) t ON 1 = 1
            FORBIDDEN_FUNCTION | SELECT CASE WHEN 1 = 1 THEN SLEEP(5) END
            FORBIDDEN_FUNCTION | SELECT * FROM orders WHERE EXISTS (SELECT 1 FROM users WHERE SLEEP(1) = 0)
            FORBIDDEN_SCHEMA | SELECT * FROM mysql.user
            FORBIDDEN_SCHEMA | SELECT table_name FROM information_schema.tables
            FORBIDDEN_SCHEMA | SELECT * FROM performance_schema.threads
            FORBIDDEN_SCHEMA | SELECT * FROM sys.version
            FORBIDDEN_SCHEMA | SELECT * FROM users WHERE id IN (SELECT 1 FROM mysql.user)
            FORBIDDEN_SCHEMA | SELECT id FROM users UNION SELECT user FROM mysql.user
            USER_VARIABLE    | SELECT @@version
            USER_VARIABLE    | SELECT @a := 1
            USER_VARIABLE    | SELECT * FROM users WHERE id = @uid
            UNTERMINATED_LITERAL | SELECT * FROM users WHERE name = 'abc
            EMPTY            | '   '
            """)
    void rejectsWithCategory(String expectedCode, String sql) {
        assertThatThrownBy(() -> SqlGuard.validate(sql))
                .isInstanceOf(SqlRejectedException.class)
                .satisfies(e -> assertThat(((SqlRejectedException) e).code()).isIn((Object[]) expectedCode.split("/")));
    }

    /** INTO OUTFILE/DUMPFILE must be rejected however the parser models it (as INTO, or as unparseable) */
    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * FROM users INTO OUTFILE '/tmp/x'",
            "SELECT * FROM users INTO DUMPFILE '/tmp/x'",
            "SELECT * FROM users WHERE 1 = 1 OR 1 = 1 INTO OUTFILE '/var/lib/mysql-files/x.csv'"
    })
    void rejectsFileWrites(String sql) {
        assertThatThrownBy(() -> SqlGuard.validate(sql)).isInstanceOf(SqlRejectedException.class);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> SqlGuard.validate(null))
                .isInstanceOf(SqlRejectedException.class)
                .satisfies(e -> assertThat(((SqlRejectedException) e).code()).isEqualTo("EMPTY"));
    }

    @Test
    void parseErrorsAreRejectedWithReadableMessage() {
        assertThatThrownBy(() -> SqlGuard.validate("SELEC * FROM users"))
                .isInstanceOf(SqlRejectedException.class)
                .satisfies(e -> assertThat(((SqlRejectedException) e).code()).isIn("PARSE_ERROR", "NOT_SELECT"))
                .hasMessageNotContaining("\n");
    }

    @Test
    void rejectionMessagesNeverContainCredentialsOrInternals() {
        for (String sql : List.of("SELECT * FROM mysql.user", "DROP TABLE x", "SELECT SLEEP(1)", "SELECT 1; SELECT 2")) {
            try {
                SqlGuard.validate(sql);
            } catch (SqlRejectedException e) {
                assertThat(e.getMessage()).doesNotContain("agent_ro", "password", "jdbc:", "3307");
            }
        }
    }

    // ===================== Regression: real generated SQL must still be allowed =====================

    /**
     * Distinct SQL statements the agent really generated for the Sakila evaluation questions (exported from saved traces),
     * covering joins, aggregates, GROUP BY and ORDER BY. The syntax-tree validation must not reject any of them, or the agent would be interrupted.
     */
    @Test
    void allRealGeneratedSqlIsStillAllowed() throws Exception {
        List<String> corpus;
        try (InputStream in = getClass().getResourceAsStream("/sql-corpus/sakila-generated-sql.json")) {
            corpus = new ObjectMapper().readValue(in, new TypeReference<>() {
            });
        }
        assertThat(corpus).hasSizeGreaterThanOrEqualTo(10);
        List<String> rejected = new ArrayList<>();
        for (String sql : corpus) {
            try {
                SqlGuard.validate(sql);
            } catch (SqlRejectedException e) {
                rejected.add(e.code() + " | " + sql.replace('\n', ' '));
            }
        }
        assertThat(rejected).as("Legitimate generated SQL was rejected").isEmpty();
    }
}
