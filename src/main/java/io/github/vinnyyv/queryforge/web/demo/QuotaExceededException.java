package io.github.vinnyyv.queryforge.web.demo;

/**
 * A demo quota was hit. Mapped to HTTP 429 with a Retry-After header.
 *
 * @see DemoGuard
 */
public class QuotaExceededException extends RuntimeException {

    private final String code;
    private final long retryAfterSeconds;

    public QuotaExceededException(String code, String message, long retryAfterSeconds) {
        super(message);
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    /** RATE_LIMITED (this IP), DAILY_LIMIT (everyone, until UTC midnight) or BUSY (too many runs at once) */
    public String code() {
        return code;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
