package io.github.vinnyyv.queryforge.rag;

import io.github.vinnyyv.queryforge.rag.SchemaModel.Col;
import io.github.vinnyyv.queryforge.rag.SchemaModel.DimValue;
import io.github.vinnyyv.queryforge.rag.SchemaModel.SchemaDoc;
import io.github.vinnyyv.queryforge.rag.SchemaModel.Tbl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schema catalog learned from MySQL metadata at startup, so the agent can work on any MySQL database
 * without a hand-written catalog.
 * <p>
 * What it reads (all through the read-only {@code agent_ro} connection, with fixed, parameterized queries;
 * this is trusted application code, separate from model-generated SQL, which still goes through SqlGuard):
 * <ul>
 *   <li>{@code information_schema.TABLES / COLUMNS / KEY_COLUMN_USAGE}: tables and views, column types and
 *       comments, primary keys, foreign keys (join paths) and estimated row counts;</li>
 *   <li>ENUM/SET value lists parsed from the column type;</li>
 *   <li>low-cardinality text columns (≤ {@value #MAX_SAMPLED_VALUES} distinct values) sampled with a bounded
 *       {@code GROUP BY ... LIMIT}, so entity linking can map "Action" → {@code category.name}. Columns that look
 *       like personal data (email, phone, password, address) are never sampled.</li>
 * </ul>
 */
public class IntrospectedSchemaCatalog implements SchemaCatalog {

    private static final Logger log = LoggerFactory.getLogger(IntrospectedSchemaCatalog.class);

    static final int MAX_SAMPLED_VALUES = 30;
    private static final long MAX_ROWS_TO_SAMPLE = 200_000;
    private static final int MAX_VALUE_LENGTH = 60;
    private static final Pattern ENUM_VALUES = Pattern.compile("'((?:[^'\\\\]|\\\\.|'')*)'");
    private static final Set<String> SAMPLE_TYPES = Set.of("char", "varchar");
    private static final Pattern SENSITIVE = Pattern.compile("(?i)(email|e_mail|phone|mobile|password|passwd|token|secret|address|postal|zip)");

    private final String database;
    private final String description;
    private final List<Tbl> tables;
    private final List<DimValue> dims;
    private final List<SchemaDoc> docs;

    IntrospectedSchemaCatalog(String database, String description, List<Tbl> tables, List<DimValue> dims) {
        this.database = database;
        this.description = description;
        this.tables = List.copyOf(tables);
        this.dims = List.copyOf(dims);
        this.docs = buildDocuments(this.tables, this.dims);
    }

    /** Reads metadata of {@code database} through the given read-only connection. */
    public static IntrospectedSchemaCatalog load(JdbcTemplate jdbc, String database, String description) {
        long start = System.currentTimeMillis();
        Map<String, TableMeta> tables = new LinkedHashMap<>();
        jdbc.query("""
                SELECT TABLE_NAME, TABLE_TYPE, TABLE_ROWS, TABLE_COMMENT
                FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? ORDER BY TABLE_NAME""",
                rs -> {
                    String name = rs.getString(1);
                    long rows = rs.getLong(3);
                    tables.put(name, new TableMeta(name, "VIEW".equalsIgnoreCase(rs.getString(2)),
                            rs.wasNull() ? -1 : rows, nullToEmpty(rs.getString(4))));
                }, database);

        Map<String, String> fkTargets = new LinkedHashMap<>();
        Map<String, List<String>> referencedBy = new LinkedHashMap<>();
        jdbc.query("""
                SELECT TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME
                FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA = ? AND REFERENCED_TABLE_NAME IS NOT NULL""",
                rs -> {
                    fkTargets.put(rs.getString(1) + "." + rs.getString(2), rs.getString(3) + "." + rs.getString(4));
                    referencedBy.computeIfAbsent(rs.getString(3), k -> new ArrayList<>()).add(rs.getString(1));
                }, database);

        List<DimValue> dims = new ArrayList<>();
        jdbc.query("""
                SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, DATA_TYPE, COLUMN_KEY, COLUMN_COMMENT
                FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = ? ORDER BY TABLE_NAME, ORDINAL_POSITION""",
                rs -> {
                    TableMeta t = tables.get(rs.getString(1));
                    if (t == null) {
                        return;
                    }
                    String col = rs.getString(2);
                    String colType = rs.getString(3);
                    String dataType = rs.getString(4).toLowerCase(Locale.ROOT);
                    String key = nullToEmpty(rs.getString(5));
                    String qualified = t.name + "." + col;
                    List<String> notes = new ArrayList<>();
                    if ("PRI".equals(key)) {
                        notes.add("primary key");
                    }
                    String fk = fkTargets.get(qualified);
                    if (fk != null) {
                        notes.add("foreign key → " + fk);
                    }
                    String comment = nullToEmpty(rs.getString(6));
                    if (!comment.isBlank()) {
                        notes.add(comment);
                    }
                    if ("enum".equals(dataType) || "set".equals(dataType)) {
                        List<String> values = parseEnumValues(colType);
                        notes.add(("set".equals(dataType) ? "any combination of " : "one of ") + String.join(", ", values));
                        dims.add(new DimValue(qualified, qualified, values, dataType.toUpperCase(Locale.ROOT) + " values"));
                    }
                    t.cols.add(new Col(col, colType, String.join("; ", notes)));
                    t.sampleCandidates.add(new String[]{col, dataType, key});
                }, database);

        // Bounded sampling of low-cardinality text columns for entity linking
        for (TableMeta t : tables.values()) {
            if (t.view || t.rows < 0 || t.rows > MAX_ROWS_TO_SAMPLE) {
                continue;
            }
            for (String[] c : t.sampleCandidates) {
                String col = c[0];
                if (!SAMPLE_TYPES.contains(c[1]) || "PRI".equals(c[2]) || SENSITIVE.matcher(col).find()) {
                    continue;
                }
                try {
                    List<String> values = jdbc.queryForList(
                            "SELECT " + quote(col) + " FROM " + quote(database) + "." + quote(t.name)
                                    + " WHERE " + quote(col) + " IS NOT NULL GROUP BY " + quote(col)
                                    + " LIMIT " + (MAX_SAMPLED_VALUES + 1), String.class);
                    if (!values.isEmpty() && values.size() <= MAX_SAMPLED_VALUES
                            && values.stream().allMatch(v -> v.length() <= MAX_VALUE_LENGTH)) {
                        dims.add(new DimValue(t.name + "." + col, t.name + "." + col, values, "sampled distinct values"));
                    }
                } catch (Exception e) {
                    log.debug("Skipped sampling {}.{}: {}", t.name, col, e.getMessage());
                }
            }
        }

        List<Tbl> tbls = new ArrayList<>();
        for (TableMeta t : tables.values()) {
            List<String> purpose = new ArrayList<>();
            if (!t.comment.isBlank()) {
                purpose.add(t.comment);
            }
            if (t.rows >= 0) {
                purpose.add("~" + t.rows + " rows");
            }
            List<String> refs = referencedBy.getOrDefault(t.name, List.of());
            if (!refs.isEmpty()) {
                purpose.add("referenced by " + String.join(", ", refs.stream().distinct().toList()));
            }
            tbls.add(new Tbl(t.name, t.view ? "view" : "table", String.join("; ", purpose), t.cols));
        }
        log.info("Introspected schema '{}': {} tables/views, {} value sets, in {} ms",
                database, tbls.size(), dims.size(), System.currentTimeMillis() - start);
        return new IntrospectedSchemaCatalog(database, description, tbls, dims);
    }

    static List<String> parseEnumValues(String columnType) {
        List<String> values = new ArrayList<>();
        Matcher m = ENUM_VALUES.matcher(columnType);
        while (m.find()) {
            values.add(m.group(1).replace("''", "'"));
        }
        return values;
    }

    static List<SchemaDoc> buildDocuments(List<Tbl> tables, List<DimValue> dims) {
        List<SchemaDoc> docs = new ArrayList<>();
        for (Tbl t : tables) {
            String cols = String.join(", ", t.cols().stream().map(Col::name).toList());
            // "referenced by …" is shown when the table is rendered, but kept out of the indexed text: otherwise every
            // table that payment/rental point to would match those words and crowd out the tables actually asked about
            String indexed = java.util.Arrays.stream(t.purpose().split("; "))
                    .filter(p -> !p.isBlank() && !p.startsWith("referenced by"))
                    .collect(java.util.stream.Collectors.joining("; "));
            docs.add(new SchemaDoc("table:" + t.name(), "table", t.name(), t.name(),
                    "Table " + t.name() + " (" + t.kind() + ")" + (indexed.isBlank() ? "" : ": " + indexed)
                            + "\nColumns: " + cols));
            for (Col c : t.cols()) {
                docs.add(new SchemaDoc("col:" + t.name() + "." + c.name(), "column", t.name(), t.name() + "." + c.name(),
                        "Column " + t.name() + "." + c.name() + " (" + c.type() + ")"
                                + (c.comment().isBlank() ? "" : ": " + c.comment()) + "\nTable: " + t.name()));
            }
        }
        for (DimValue dv : dims) {
            docs.add(new SchemaDoc("value:" + dv.column(), "value", dv.column().substring(0, dv.column().indexOf('.')),
                    dv.column(), "Values of " + dv.column() + ": " + String.join(", ", dv.values())));
        }
        return docs;
    }

    private static String quote(String identifier) {
        return "`" + identifier.replace("`", "``") + "`";
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static final class TableMeta {
        final String name;
        final boolean view;
        final long rows;
        final String comment;
        final List<Col> cols = new ArrayList<>();
        final List<String[]> sampleCandidates = new ArrayList<>();

        TableMeta(String name, boolean view, long rows, String comment) {
            this.name = name;
            this.view = view;
            this.rows = rows;
            this.comment = comment;
        }
    }

    // ---------- SchemaCatalog ----------

    @Override
    public String source() {
        return "introspected";
    }

    @Override
    public String databaseName() {
        return database;
    }

    @Override
    public String domainDescription() {
        return description == null || description.isBlank()
                ? "a read-only MySQL database `" + database + "`"
                : description;
    }

    @Override
    public List<SchemaDoc> documents() {
        return docs;
    }

    @Override
    public Optional<Tbl> table(String name) {
        return tables.stream().filter(t -> t.name().equalsIgnoreCase(name)).findFirst();
    }

    @Override
    public List<DimValue> dimValues() {
        return dims;
    }

    @Override
    public List<String> promptRules() {
        return List.of(
                "Join tables only along the foreign keys shown by schema_search (\"foreign key → table.column\").",
                "Monetary totals usually come from a payment/amount column; do not multiply by row counts after joins.");
    }

    @Override
    public List<String> criticChecks() {
        return List.of(
                "A join that does not follow the foreign keys, or that duplicates rows before SUM/COUNT.",
                "A filter on the wrong column or value (check the value lists returned by schema_search).");
    }

    @Override
    public String searchHint() {
        return "The schema was learned from the database itself: write search queries with English business terms "
                + "and likely table/column names (e.g. \"film rental count category\").";
    }

    @Override
    public String descriptionLanguage() {
        return "English";
    }
}
