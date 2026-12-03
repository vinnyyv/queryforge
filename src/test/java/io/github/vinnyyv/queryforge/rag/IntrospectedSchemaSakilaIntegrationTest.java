package io.github.vinnyyv.queryforge.rag;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Learns the real Sakila schema from MySQL metadata through the read-only agent_ro account.
 * Skipped when BIZ_DB_PASSWORD is not set or the local MySQL / sakila database is not available.
 * Connection settings come from the environment (DB_HOST, DB_PORT, BIZ_DB_USER, BIZ_DB_PASSWORD).
 */
@EnabledIf("sakilaAvailable")
class IntrospectedSchemaSakilaIntegrationTest {

    private static final String URL = "jdbc:mysql://" + env("DB_HOST", "localhost") + ":" + env("DB_PORT", "3307")
            + "/sakila?useSSL=false&allowPublicKeyRetrieval=true";
    private static final String USER = env("BIZ_DB_USER", "agent_ro");
    private static final String PASSWORD = System.getenv("BIZ_DB_PASSWORD");
    private static HikariDataSource ds;
    private static IntrospectedSchemaCatalog catalog;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    static boolean sakilaAvailable() {
        if (PASSWORD == null || PASSWORD.isBlank()) {
            return false;
        }
        try (Connection c = DriverManager.getConnection(URL, USER, PASSWORD)) {
            return c.isValid(2);
        } catch (Exception e) {
            return false;
        }
    }

    @BeforeAll
    static void load() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(URL);
        cfg.setUsername(USER);
        cfg.setPassword(PASSWORD);
        cfg.setReadOnly(true);
        ds = new HikariDataSource(cfg);
        catalog = IntrospectedSchemaCatalog.load(new JdbcTemplate(ds), "sakila", "");
    }

    @AfterAll
    static void close() {
        if (ds != null) {
            ds.close();
        }
    }

    @Test
    void learnsAllTablesAndViews() {
        for (String t : List.of("film", "actor", "film_actor", "category", "film_category", "inventory", "rental",
                "payment", "customer", "address", "city", "country", "staff", "store", "language")) {
            assertThat(catalog.table(t)).as(t).isPresent();
        }
        assertThat(catalog.table("customer_list")).hasValueSatisfying(v -> assertThat(v.kind()).isEqualTo("view"));
    }

    @Test
    void learnsPrimaryAndForeignKeys() {
        var rental = catalog.table("rental").orElseThrow();
        assertThat(rental.cols()).anySatisfy(c -> {
            assertThat(c.name()).isEqualTo("inventory_id");
            assertThat(c.comment()).contains("foreign key → inventory.inventory_id");
        });
        assertThat(catalog.table("film").orElseThrow().purpose()).contains("referenced by");
    }

    @Test
    void learnsEnumValuesAndSamplesLowCardinalityColumns() {
        assertThat(catalog.dimValues()).anySatisfy(dv -> {
            assertThat(dv.column()).isEqualTo("film.rating");
            assertThat(dv.values()).contains("G", "PG-13", "NC-17");
        });
        assertThat(catalog.dimValues()).anySatisfy(dv -> {
            assertThat(dv.column()).isEqualTo("category.name");
            assertThat(dv.values()).contains("Action", "Sports", "Sci-Fi");
        });
        // Personal-data columns are never sampled
        assertThat(catalog.dimValues()).noneMatch(dv -> dv.column().contains("email") || dv.column().contains("phone"));
    }

    @Test
    void retrieverFindsTheRightTablesForEnglishQuestions() {
        var retriever = new HybridSchemaRetriever(new org.springframework.beans.factory.support.StaticListableBeanFactory()
                .getBeanProvider(org.springframework.ai.vectorstore.redis.RedisVectorStore.class),
                new io.github.vinnyyv.queryforge.config.AgentProperties(10, null, null,
                        new io.github.vinnyyv.queryforge.config.AgentProperties.Rag("localhost", 6380, 8, 20), null, null, null),
                catalog);
        var tables = retriever.retrieve("films rented most rental inventory", 8).stream()
                .map(SchemaModel.SchemaDoc::table).distinct().toList();
        assertThat(tables).contains("rental", "inventory");
        var cat = retriever.retrieve("category revenue payments", 8).stream()
                .map(SchemaModel.SchemaDoc::table).distinct().toList();
        assertThat(cat).contains("category", "payment");
    }
}
