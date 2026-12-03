package io.github.vinnyyv.queryforge.tool;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.UserVariable;
import net.sf.jsqlparser.expression.VariableAssignment;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.Locale;
import java.util.Set;

/**
 * Read-only SQL validation (application layer; the database layer adds the agent_ro read-only account, a read-only
 * <p>
 * connection, a timeout and a row limit). Two stages, replacing the original regex blacklist:
 * <ol>
 *   <li><b>Lexical pre-scan (aware of string literals)</b>: outside quotes, rejects comments ({@code --}, {@code #}, {@code /* *\/})
 *       and stacked statements. Comments must be rejected before parsing: MySQL executable comments {@code /*! ... *\/}
 *       are comments to the parser but executed by MySQL, so an AST-only check could be bypassed. {@code #} or {@code ;} inside literals are fine.</li>
 *   <li><b>JSqlParser syntax tree</b>: exactly one statement, which must be a SELECT (including WITH / UNION / parenthesised);
 *       the whole tree is walked (every subquery, CTE, UNION branch, JOIN and expression subquery) and SELECT ... INTO,
 *       FOR UPDATE / FOR SHARE locking reads, user variables, system schemas and dangerous functions are rejected.</li>
 * </ol>
 * Rejection messages are written for the model (returned as tool errors so it can rewrite) and never contain connection or account details.
 */
public final class SqlGuard {

    /** Functions with side effects, file access or that can block for a long time (MySQL built-ins, case-insensitive) */
    static final Set<String> FORBIDDEN_FUNCTIONS = Set.of(
            "sleep", "benchmark", "get_lock", "release_lock", "release_all_locks", "is_free_lock", "is_used_lock",
            "load_file", "master_pos_wait", "source_pos_wait", "wait_for_executed_gtid_set",
            "wait_until_sql_thread_after_gtids", "sys_exec", "sys_eval");

    /** System schemas: only business databases may be queried (permissions already deny these; defence in depth + clearer errors) */
    static final Set<String> FORBIDDEN_SCHEMAS = Set.of(
            "mysql", "information_schema", "performance_schema", "sys");

    private SqlGuard() {
    }

    /**
     * @throws SqlRejectedException when validation fails; {@link SqlRejectedException#code()} is the rejection category
     */
    public static void validate(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new SqlRejectedException("EMPTY", "SQL must not be empty");
        }
        String body = lexicalScan(sql.strip());

        Statements statements;
        try {
            // Match MySQL's default sql_mode and the lexical scan above: backslash escapes characters inside literals.
            // Both must agree on where a literal ends, otherwise comments or extra statements could hide in the gap.
            statements = CCJSqlParserUtil.parseStatements(body, parser -> parser.withBackslashEscapeCharacter(true));
        } catch (JSQLParserException | RuntimeException e) {
            throw new SqlRejectedException("PARSE_ERROR",
                    "SQL could not be parsed (only a single standard MySQL SELECT is accepted): " + firstLine(e.getMessage()));
        }
        if (statements == null || statements.size() != 1) {
            throw new SqlRejectedException("MULTI_STATEMENT", "Only a single statement is allowed");
        }
        Statement stmt = statements.get(0);
        if (!(stmt instanceof Select select)) {
            throw new SqlRejectedException("NOT_SELECT",
                    "Only read-only SELECT queries are allowed; found a " + stmt.getClass().getSimpleName() + " statement");
        }
        new SafetyVisitor().check(select);
    }

    /**
     * Understands '...', "..." and `...` quotes (with backslash escapes and doubled quotes) and only checks for comments
     * and semicolons outside them. One trailing semicolon is allowed (and stripped); any other semicolon means stacked statements.
     */
    static String lexicalScan(String sql) {
        char quote = 0;
        int n = sql.length();
        for (int i = 0; i < n; i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == '\\' && quote != '`' && i + 1 < n) {
                    i++; // skip the escaped character
                } else if (c == quote) {
                    if (i + 1 < n && sql.charAt(i + 1) == quote) {
                        i++; // a doubled quote '' is one quote inside the literal
                    } else {
                        quote = 0;
                    }
                }
                continue;
            }
            switch (c) {
                case '\'', '"', '`' -> quote = c;
                case '#' -> throw comment();
                case '-' -> {
                    if (i + 1 < n && sql.charAt(i + 1) == '-') {
                        throw comment();
                    }
                }
                case '/' -> {
                    if (i + 1 < n && sql.charAt(i + 1) == '*') {
                        throw comment();
                    }
                }
                case ';' -> {
                    if (!sql.substring(i + 1).isBlank()) {
                        throw new SqlRejectedException("MULTI_STATEMENT", "Only a single statement is allowed; remove the extra semicolon-separated SQL");
                    }
                    return sql.substring(0, i).strip();
                }
                default -> {
                }
            }
        }
        if (quote != 0) {
            throw new SqlRejectedException("UNTERMINATED_LITERAL", "The SQL has an unterminated quote");
        }
        return sql;
    }

    private static SqlRejectedException comment() {
        return new SqlRejectedException("COMMENT",
                "Comments are not allowed in SQL (--, #, /* */, including MySQL executable comments /*! */); remove them and retry");
    }

    private static String firstLine(String msg) {
        if (msg == null) {
            return "syntax error";
        }
        String line = msg.strip().split("\\R", 2)[0];
        return line.length() > 200 ? line.substring(0, 200) + "…" : line;
    }

    /**
     * Reuses JSqlParser's TablesNamesFinder for a full-tree walk (it already descends into subqueries, CTEs, UNIONs, JOINs
     * and expression subqueries) and adds security checks in the node callbacks.
     */
    private static final class SafetyVisitor extends TablesNamesFinder<Void> {

        void check(Select select) {
            checkSelectFlags(select);
            try {
                getTables((Statement) select);
            } catch (SqlRejectedException e) {
                throw e;
            } catch (UnsupportedOperationException e) {
                throw new SqlRejectedException("UNSUPPORTED_SYNTAX",
                        "The SQL uses syntax that cannot be safely validated; rewrite it as a plain SELECT: " + firstLine(e.getMessage()));
            }
        }

        /** Locking reads and INTO can appear at any level (including a whole UNION), so every Select node is checked */
        private static void checkSelectFlags(Select select) {
            if (select.getForMode() != null || select.getForUpdateTable() != null) {
                throw new SqlRejectedException("LOCKING_READ", "Locking reads (FOR UPDATE / FOR SHARE) are not allowed");
            }
            if (select instanceof PlainSelect ps
                    && ((ps.getIntoTables() != null && !ps.getIntoTables().isEmpty()) || ps.getIntoTempTable() != null)) {
                throw new SqlRejectedException("SELECT_INTO", "SELECT ... INTO is not allowed (it writes to a table, variable or file)");
            }
        }

        @Override
        public <S> Void visit(PlainSelect plainSelect, S context) {
            checkSelectFlags(plainSelect);
            return super.visit(plainSelect, context);
        }

        @Override
        public <S> Void visit(SetOperationList list, S context) {
            checkSelectFlags(list);
            return super.visit(list, context);
        }

        @Override
        public <S> Void visit(Function function, S context) {
            String name = function.getName();
            if (name != null) {
                String bare = name.replace("`", "").toLowerCase(Locale.ROOT);
                String simple = bare.contains(".") ? bare.substring(bare.lastIndexOf('.') + 1) : bare;
                if (FORBIDDEN_FUNCTIONS.contains(simple)) {
                    throw new SqlRejectedException("FORBIDDEN_FUNCTION", "The function " + simple.toUpperCase(Locale.ROOT) + " is not allowed");
                }
            }
            return super.visit(function, context);
        }

        @Override
        public <S> Void visit(Table table, S context) {
            String schema = table.getSchemaName();
            if (schema != null && FORBIDDEN_SCHEMAS.contains(schema.replace("`", "").toLowerCase(Locale.ROOT))) {
                throw new SqlRejectedException("FORBIDDEN_SCHEMA", "Only the business database may be queried; the system schema " + schema + " is not allowed");
            }
            return super.visit(table, context);
        }

        @Override
        public <S> Void visit(UserVariable var, S context) {
            throw new SqlRejectedException("USER_VARIABLE", "@ variables are not allowed (they read or write session state)");
        }

        @Override
        public <S> Void visit(VariableAssignment assignment, S context) {
            throw new SqlRejectedException("USER_VARIABLE", "Variable assignment is not allowed");
        }
    }
}
