package io.github.vinnyyv.queryforge.memory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * A conversation (the container of a multi-turn exchange). The id is a server-generated UUID:
 * the frontend omits conversationId on the first question, receives it in the response, and sends it with follow-ups to keep context.
 */
@Entity
@Table(name = "conversation")
public class ConversationEntity {

    @Id
    @Column(length = 36)
    private String id;

    /** The first characters of the first question, used only for list display */
    @Column(length = 64, nullable = false)
    private String title;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    protected ConversationEntity() {
    }

    public ConversationEntity(String id, String title) {
        this.id = id;
        this.title = title;
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    public void touch() {
        this.updatedAt = LocalDateTime.now();
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
