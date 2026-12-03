package io.github.vinnyyv.queryforge.memory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * One message in a conversation. Only the user question and the final assistant answer are stored;
 * intermediate tool calls belong to the execution trace (trace module), not to conversation memory.
 */
@Entity
@Table(name = "chat_message", indexes = @Index(name = "idx_conversation", columnList = "conversationId, id"))
public class ChatMessageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 36, nullable = false)
    private String conversationId;

    /** user / assistant */
    @Column(length = 16, nullable = false)
    private String role;

    /** Explicit TEXT: Hibernate would map a @Lob NOT NULL String to tinytext (255 bytes), which long answers exceed */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ChatMessageEntity() {
    }

    public ChatMessageEntity(String conversationId, String role, String content) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public String getConversationId() {
        return conversationId;
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
