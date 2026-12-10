package io.github.vinnyyv.queryforge.web;

import io.github.vinnyyv.queryforge.agent.AgentEventListener;
import io.github.vinnyyv.queryforge.agent.AgentExecutor;
import io.github.vinnyyv.queryforge.agent.AgentResult;
import io.github.vinnyyv.queryforge.agent.AgentStep;
import io.github.vinnyyv.queryforge.agent.LlmErrors;
import io.github.vinnyyv.queryforge.memory.ConversationService;
import io.github.vinnyyv.queryforge.trace.TraceService;
import io.github.vinnyyv.queryforge.web.demo.DemoGuard;
import io.github.vinnyyv.queryforge.web.demo.QuotaExceededException;
import io.github.vinnyyv.queryforge.web.demo.Visitors;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Chat API. Orchestrates one question end to end: load history → run the ReAct loop → save to memory → persist the trace.
 * <p>
 * Two entry points share the same orchestration:
 * <ul>
 * <li>POST /api/chat        — synchronous JSON, handy for curl/scripts (used by the eval)</li>
 * <li>POST /api/chat/stream — SSE streaming, used by the web UI. Events:
 *     meta (conversation id) → delta (text) *n → tool (tool started) / step (step finished) *n
 *     → done (final result); on failure an error event</li>
 * </ul>
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    /** SSE timeout: even the worst case of multi-round reasoning plus SQL retries should finish within 5 minutes */
    private static final long SSE_TIMEOUT_MS = 5 * 60 * 1000L;

    private final AgentExecutor agentExecutor;
    private final ConversationService conversationService;
    private final TraceService traceService;
    private final DemoGuard demoGuard;

    /** The ReAct loop blocks throughout (streamed model calls + JDBC), so one virtual thread per request fits well */
    private final ExecutorService sseExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(AgentExecutor agentExecutor,
                          ConversationService conversationService,
                          TraceService traceService,
                          DemoGuard demoGuard) {
        this.agentExecutor = agentExecutor;
        this.conversationService = conversationService;
        this.traceService = traceService;
        this.demoGuard = demoGuard;
    }

    /**
     * @param conversationId empty starts a new conversation (returned in the response); send it with follow-ups to keep context
     * @param image          optional image input (multimodal): a data URI (data:image/png;base64,...) or plain base64,
     *                       e.g. a dashboard or table screenshot; empty means text only
     */
    public record ChatRequest(String question, String conversationId, String image) {
    }

    public record ChatResponse(String conversationId, Long traceId, boolean success,
                               String answer, String sql, String queryResult, String chartOption,
                               List<AgentStep> steps) {
    }

    /** Payload of the done event. Steps were already pushed one by one as step events, so they are not repeated here */
    public record StreamDone(String conversationId, Long traceId, boolean success,
                             String answer, String sql, String queryResult, String chartOption) {
    }

    @PostMapping("/chat")
    public ChatResponse chat(@RequestBody ChatRequest request, HttpServletRequest http) {
        String question = validateQuestion(request);
        String visitorId = Visitors.current(http);

        try (DemoGuard.Permit ignored = demoGuard.acquire(http.getRemoteAddr(), question)) {
            return runSync(request, question, visitorId);
        }
    }

    private ChatResponse runSync(ChatRequest request, String question, String visitorId) {
        String conversationId = conversationService.getOrCreate(request.conversationId(), question);
        List<Message> history = conversationService.loadHistory(conversationId);
        List<Media> media = buildMedia(request.image());

        long start = System.currentTimeMillis();
        AgentResult result = agentExecutor.run(question, history, AgentEventListener.NOOP, media);
        long durationMs = System.currentTimeMillis() - start;

        conversationService.appendTurn(conversationId, question, result.answer());
        Long traceId = traceService.save(conversationId, visitorId, question, result, durationMs);

        return new ChatResponse(conversationId, traceId, result.success(),
                result.answer(), result.sql(), result.queryResult(), result.chartOption(), result.steps());
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatRequest request, HttpServletRequest http) {
        String question = validateQuestion(request);
        String visitorId = Visitors.current(http);
        // Admission happens before the stream opens, so a rejection is a plain HTTP 429 the UI can show.
        // The permit lives until the agent thread finishes, not until this method returns.
        DemoGuard.Permit permit = demoGuard.acquire(http.getRemoteAddr(), question);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        sseExecutor.execute(() -> {
            try (permit) {
                String conversationId = conversationService.getOrCreate(request.conversationId(), question);
                send(emitter, "meta", Map.of("conversationId", conversationId));

                List<Message> history = conversationService.loadHistory(conversationId);
                List<Media> media = buildMedia(request.image());
                long start = System.currentTimeMillis();
                AgentResult result = agentExecutor.run(question, history, sseListener(emitter), media);
                long durationMs = System.currentTimeMillis() - start;

                // Persist even if the client disconnected: memory and traces must not depend on delivery
                conversationService.appendTurn(conversationId, question, result.answer());
                Long traceId = traceService.save(conversationId, visitorId, question, result, durationMs);

                send(emitter, "done", new StreamDone(conversationId, traceId, result.success(),
                        result.answer(), result.sql(), result.queryResult(), result.chartOption()));
                emitter.complete();
            } catch (Exception e) {
                // Classify model timeout/overload/rate limit/key errors into readable messages; the frontend uses retryable to offer a retry
                LlmErrors.LlmError err = e instanceof IllegalArgumentException
                        ? new LlmErrors.LlmError("BAD_REQUEST", e.getMessage(), false, 400)
                        : LlmErrors.classify(e);
                log.error("SSE chat failed [{}]", err.code(), e);
                send(emitter, "error", Map.of("code", err.code(), "message", err.message(),
                        "retryable", err.retryable()));
                emitter.complete();
            }
        });
        return emitter;
    }

    private AgentEventListener sseListener(SseEmitter emitter) {
        return new AgentEventListener() {
            @Override
            public void onTextDelta(int round, String delta) {
                send(emitter, "delta", Map.of("round", round, "text", delta));
            }

            @Override
            public void onToolCallStart(int round, String toolName, String argumentsJson) {
                send(emitter, "tool", Map.of("round", round, "name", toolName, "input", argumentsJson));
            }

            @Override
            public void onStep(AgentStep step) {
                send(emitter, "step", step);
            }
        };
    }

    /**
     * Push failures (client disconnected, etc.) are logged, never thrown: callbacks run on the agent thread and throwing
     * would abort the ReAct loop, leaving the turn incomplete and unsaved.
     */
    private void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            log.debug("SSE push failed (client may have disconnected): event={} cause={}", event, e.getMessage());
        }
    }

    /** Bad /api/chat arguments → 400 (empty question, invalid image, etc.) */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> onBadRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("code", "BAD_REQUEST", "message", String.valueOf(e.getMessage()), "retryable", false));
    }

    /** Demo quota used up → 429 with Retry-After, so clients know when to come back */
    @ExceptionHandler(QuotaExceededException.class)
    public ResponseEntity<Map<String, Object>> onQuota(QuotaExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()))
                .body(Map.of("code", e.code(), "message", e.getMessage(), "retryable", !"DAILY_LIMIT".equals(e.code()),
                        "retryAfterSeconds", e.retryAfterSeconds()));
    }

    /** Model/runtime errors from /api/chat → 503/504/502 by category instead of a generic 500 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> onFailure(Exception e) {
        LlmErrors.LlmError err = LlmErrors.classify(e);
        log.error("Chat failed [{}]", err.code(), e);
        return ResponseEntity.status(err.httpStatus())
                .body(Map.of("code", err.code(), "message", err.message(), "retryable", err.retryable()));
    }

    private String validateQuestion(ChatRequest request) {
        if (request.question() == null || request.question().isBlank()) {
            throw new IllegalArgumentException("question must not be empty");
        }
        return request.question().strip();
    }

    /**
     * Parses the request's image field into a Spring AI {@link Media}: accepts a data URI
     * (data:image/png;base64,..., with its own MIME type) or plain base64 (treated as image/png).
     * Parse failures are thrown so the caller returns 400/500 instead of silently ignoring them.
     */
    private List<Media> buildMedia(String image) {
        if (image == null || image.isBlank()) {
            return List.of();
        }
        String data = image.trim();
        String mime = "image/png";
        if (data.startsWith("data:")) {
            int comma = data.indexOf(',');
            if (comma < 0) {
                throw new IllegalArgumentException("Invalid image data URI");
            }
            String header = data.substring("data:".length(), comma); // e.g. image/png;base64
            int semi = header.indexOf(';');
            mime = semi > 0 ? header.substring(0, semi) : header;
            data = data.substring(comma + 1);
        }
        byte[] bytes = Base64.getDecoder().decode(data);
        Media media = Media.builder()
                .mimeType(MimeTypeUtils.parseMimeType(mime))
                .data(new ByteArrayResource(bytes))
                .build();
        return List.of(media);
    }

    @PreDestroy
    void shutdown() {
        sseExecutor.shutdownNow();
    }
}
