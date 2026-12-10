package io.github.vinnyyv.queryforge.web.demo;

import jakarta.servlet.http.HttpServletRequest;

/** Reads the visitor id that {@link VisitorFilter} put on the request */
public final class Visitors {

    static final String ATTRIBUTE = "queryforge.visitorId";

    private Visitors() {
    }

    /** The visitor id, or null when demo mode is off (then history is not scoped) */
    public static String current(HttpServletRequest request) {
        Object v = request.getAttribute(ATTRIBUTE);
        return v instanceof String s ? s : null;
    }
}
