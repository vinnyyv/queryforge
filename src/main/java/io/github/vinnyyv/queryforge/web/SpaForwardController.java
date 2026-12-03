package io.github.vinnyyv.queryforge.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Routing fallback for the React SPA (built into static/app/): /app and extension-less client routes below it
 * (e.g. /app/workspace, /app/history) are forwarded to index.html for the client router. Static assets and /api are unaffected.
 */
@Controller
public class SpaForwardController {

    @GetMapping({"/app", "/app/", "/app/{path:[^.]*}"})
    public String forward() {
        return "forward:/app/index.html";
    }

    /** The previous static UI stays available at /legacy/ (the root / now redirects to the new app) */
    @GetMapping({"/legacy", "/legacy/"})
    public String legacy() {
        return "forward:/legacy/index.html";
    }
}
