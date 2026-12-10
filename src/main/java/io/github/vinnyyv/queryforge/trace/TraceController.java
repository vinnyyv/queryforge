package io.github.vinnyyv.queryforge.trace;

import io.github.vinnyyv.queryforge.web.demo.Visitors;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Trace replay API: the list is filtered by conversation and the detail includes all steps.
 * The frontend's trace and history views consume these endpoints. In public demo mode every endpoint only sees the
 * calling visitor's traces.
 */
@RestController
@RequestMapping("/api/traces")
public class TraceController {

    private final TraceService traceService;

    public TraceController(TraceService traceService) {
        this.traceService = traceService;
    }

    @GetMapping
    public List<TraceService.TraceSummary> list(@RequestParam String conversationId, HttpServletRequest request) {
        return traceService.listByConversation(conversationId, Visitors.current(request));
    }

    /** Recent queries across conversations (used by Query History; read-only and additive, existing contracts are unchanged) */
    @GetMapping("/recent")
    public List<TraceService.TraceSummary> recent(@RequestParam(defaultValue = "50") int limit,
                                                  HttpServletRequest request) {
        return traceService.listRecent(limit, Visitors.current(request));
    }

    @GetMapping("/{id}")
    public TraceService.TraceView get(@PathVariable Long id, HttpServletRequest request) {
        return traceService.getTrace(id, Visitors.current(request));
    }

    @ExceptionHandler(TraceNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onNotFound(TraceNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("code", "NOT_FOUND", "message", e.getMessage(), "retryable", false));
    }
}
