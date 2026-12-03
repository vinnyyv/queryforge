package io.github.vinnyyv.queryforge.trace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TraceRepository extends JpaRepository<TraceEntity, Long> {

    List<TraceEntity> findByConversationIdOrderByIdAsc(String conversationId);

    /** Recent traces across conversations (used by Query History), newest first and paged */
    List<TraceEntity> findAllByOrderByIdDesc(org.springframework.data.domain.Pageable pageable);
}
