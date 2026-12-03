package io.github.vinnyyv.queryforge.tool;

/**
 * SQL rejected by {@link SqlGuard}. Extends IllegalArgumentException for compatibility with existing callers;
 * {@link #code()} is a stable rejection category used for structured error output and test assertions.
 */
public class SqlRejectedException extends IllegalArgumentException {

    private final String code;

    public SqlRejectedException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
