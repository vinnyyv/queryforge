package io.github.vinnyyv.queryforge.trace;

import io.github.vinnyyv.queryforge.agent.AgentResult;
import io.github.vinnyyv.queryforge.agent.AgentStep;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists execution traces and serves replay queries.
 */
@Service
public class TraceService {

    private final TraceRepository traceRepository;
    private final TraceStepRepository stepRepository;

    public TraceService(TraceRepository traceRepository, TraceStepRepository stepRepository) {
        this.traceRepository = traceRepository;
        this.stepRepository = stepRepository;
    }

    /**
     * Saves a whole agent run after it finishes and returns the traceId.
     *
     * @param visitorId demo visitor that asked (null outside demo mode)
     */
    @Transactional
    public Long save(String conversationId, String visitorId, String question, AgentResult result, long durationMs) {
        TraceEntity trace = traceRepository.save(new TraceEntity(
                conversationId, visitorId, question, result.success(), result.answer(), result.sql(), durationMs));
        List<AgentStep> steps = result.steps();
        List<TraceStepEntity> entities = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            AgentStep s = steps.get(i);
            entities.add(new TraceStepEntity(trace.getId(), i, s.round(), s.type(),
                    s.name(), s.input(), s.output(), s.error()));
        }
        stepRepository.saveAll(entities);
        return trace.getId();
    }

    /** Trace replay view */
    public record TraceView(Long id, String conversationId, String question, boolean success,
                            String answer, String finalSql, long durationMs, String createdAt,
                            List<StepView> steps) {
    }

    public record StepView(int stepIndex, int round, String type, String toolName,
                           String input, String output, boolean error) {
    }

    /** Trace list item (without step details) */
    public record TraceSummary(Long id, String conversationId, String question, boolean success,
                               long durationMs, String createdAt, int stepCount) {
    }

    @Transactional(readOnly = true)
    public TraceView getTrace(Long traceId, String visitorId) {
        TraceEntity trace = traceRepository.findById(traceId)
                .filter(t -> visitorId == null || visitorId.equals(t.getVisitorId()))
                .orElseThrow(() -> new TraceNotFoundException(traceId));
        List<StepView> steps = stepRepository.findByTraceIdOrderByStepIndexAsc(traceId).stream()
                .map(s -> new StepView(s.getStepIndex(), s.getRound(), s.getType(), s.getToolName(),
                        s.getInput(), s.getOutput(), s.isError()))
                .toList();
        return new TraceView(trace.getId(), trace.getConversationId(), trace.getQuestion(),
                trace.isSuccess(), trace.getAnswer(), trace.getFinalSql(), trace.getDurationMs(),
                trace.getCreatedAt().toString(), steps);
    }

    /**
     * The most recent N traces; limit is clamped to 1-200.
     *
     * @param visitorId in demo mode only this visitor's traces; null lists all conversations
     */
    @Transactional(readOnly = true)
    public List<TraceSummary> listRecent(int limit, String visitorId) {
        var page = org.springframework.data.domain.PageRequest.of(0, Math.max(1, Math.min(limit, 200)));
        List<TraceEntity> traces = visitorId == null
                ? traceRepository.findAllByOrderByIdDesc(page)
                : traceRepository.findByVisitorIdOrderByIdDesc(visitorId, page);
        return traces.stream()
                .map(t -> new TraceSummary(t.getId(), t.getConversationId(), t.getQuestion(),
                        t.isSuccess(), t.getDurationMs(), t.getCreatedAt().toString(),
                        (int) stepRepository.countByTraceId(t.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<TraceSummary> listByConversation(String conversationId, String visitorId) {
        return traceRepository.findByConversationIdOrderByIdAsc(conversationId).stream()
                .filter(t -> visitorId == null || visitorId.equals(t.getVisitorId()))
                .map(t -> new TraceSummary(t.getId(), t.getConversationId(), t.getQuestion(),
                        t.isSuccess(), t.getDurationMs(), t.getCreatedAt().toString(),
                        (int) stepRepository.countByTraceId(t.getId())))
                .toList();
    }
}
