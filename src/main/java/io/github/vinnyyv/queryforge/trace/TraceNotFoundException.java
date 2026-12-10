package io.github.vinnyyv.queryforge.trace;

/** No trace with this id, or it belongs to another demo visitor (both answer 404, so ids reveal nothing) */
public class TraceNotFoundException extends RuntimeException {

    public TraceNotFoundException(Long id) {
        super("Trace not found: " + id);
    }
}
