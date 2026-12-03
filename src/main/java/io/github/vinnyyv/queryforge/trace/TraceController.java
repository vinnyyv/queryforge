package io.github.vinnyyv.queryforge.trace;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Trace replay API: the list is filtered by conversation and the detail includes all steps.
 * The frontend's trace and history views consume these endpoints.
 */
@RestController
@RequestMapping("/api/traces")
public class TraceController {

    private final TraceService traceService;

    public TraceController(TraceService traceService) {
        this.traceService = traceService;
    }

    @GetMapping
    public List<TraceService.TraceSummary> list(@RequestParam String conversationId) {
        return traceService.listByConversation(conversationId);
    }

    /** Recent queries across conversations (used by Query History; read-only and additive, existing contracts are unchanged) */
    @GetMapping("/recent")
    public List<TraceService.TraceSummary> recent(@RequestParam(defaultValue = "50") int limit) {
        return traceService.listRecent(limit);
    }

    @GetMapping("/{id}")
    public TraceService.TraceView get(@PathVariable Long id) {
        return traceService.getTrace(id);
    }
}
