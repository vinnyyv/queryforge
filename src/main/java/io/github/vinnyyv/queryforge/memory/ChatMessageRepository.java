package io.github.vinnyyv.queryforge.memory;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, Long> {

    /** The most recent N messages, newest first (Pageable controls N); callers reverse them back to chronological order */
    List<ChatMessageEntity> findByConversationIdOrderByIdDesc(String conversationId, Pageable pageable);
}
