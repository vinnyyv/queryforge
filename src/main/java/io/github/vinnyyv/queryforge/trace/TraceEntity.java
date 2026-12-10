package io.github.vinnyyv.queryforge.trace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * Header of one agent run's trace: question, result and duration.
 * Steps are stored as TraceStepEntity rows linked by traceId (no JPA relationship mapping, so queries stay explicit).
 */
@Entity
@Table(name = "agent_trace", indexes = {
        @Index(name = "idx_trace_conversation", columnList = "conversationId, id"),
        @Index(name = "idx_trace_visitor", columnList = "visitorId, id")})
public class TraceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 36, nullable = false)
    private String conversationId;

    /** Anonymous browser id in public demo mode (scopes Query History to its owner); null otherwise */
    @Column(length = 36)
    private String visitorId;

    /** Explicit TEXT: Hibernate would map a @Lob NOT NULL String to tinytext (255 bytes) */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String question;

    @Column(nullable = false)
    private boolean success;

    @Column(columnDefinition = "MEDIUMTEXT")
    private String answer;

    /** The last successfully executed SQL; null for chit-chat questions */
    @Column(columnDefinition = "TEXT")
    private String finalSql;

    @Column(nullable = false)
    private long durationMs;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected TraceEntity() {
    }

    public TraceEntity(String conversationId, String visitorId, String question, boolean success,
                       String answer, String finalSql, long durationMs) {
        this.conversationId = conversationId;
        this.visitorId = visitorId;
        this.question = question;
        this.success = success;
        this.answer = answer;
        this.finalSql = finalSql;
        this.durationMs = durationMs;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public String getConversationId() {
        return conversationId;
    }

    public String getVisitorId() {
        return visitorId;
    }

    public String getQuestion() {
        return question;
    }

    public boolean isSuccess() {
        return success;
    }

    public String getAnswer() {
        return answer;
    }

    public String getFinalSql() {
        return finalSql;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
