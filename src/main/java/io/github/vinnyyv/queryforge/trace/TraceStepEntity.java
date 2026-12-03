package io.github.vinnyyv.queryforge.trace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One step of an execution trace, matching AgentStep: model thinking text or a tool call.
 */
@Entity
@Table(name = "agent_trace_step", indexes = @Index(name = "idx_step_trace", columnList = "traceId, stepIndex"))
public class TraceStepEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long traceId;

    /** Position within the whole trace (starting at 0); replay is ordered by it */
    @Column(nullable = false)
    private int stepIndex;

    /** ReAct round (starting at 1) */
    @Column(nullable = false)
    private int round;

    /** thought / tool_call */
    @Column(length = 16, nullable = false)
    private String type;

    /** Tool name, null for thoughts */
    @Column(length = 64)
    private String toolName;

    @Column(columnDefinition = "MEDIUMTEXT")
    private String input;

    @Column(columnDefinition = "MEDIUMTEXT")
    private String output;

    @Column(nullable = false)
    private boolean error;

    protected TraceStepEntity() {
    }

    public TraceStepEntity(Long traceId, int stepIndex, int round, String type,
                           String toolName, String input, String output, boolean error) {
        this.traceId = traceId;
        this.stepIndex = stepIndex;
        this.round = round;
        this.type = type;
        this.toolName = toolName;
        this.input = input;
        this.output = output;
        this.error = error;
    }

    public Long getId() {
        return id;
    }

    public Long getTraceId() {
        return traceId;
    }

    public int getStepIndex() {
        return stepIndex;
    }

    public int getRound() {
        return round;
    }

    public String getType() {
        return type;
    }

    public String getToolName() {
        return toolName;
    }

    public String getInput() {
        return input;
    }

    public String getOutput() {
        return output;
    }

    public boolean isError() {
        return error;
    }
}
