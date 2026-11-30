package com.kodika.kodikalab.agent.history;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentMessageRepository extends JpaRepository<AgentMessage, Long> {
    List<AgentMessage> findByConversationIdOrderByIdAsc(UUID conversationId);

    /** Newest first; the caller reverses it. */
    List<AgentMessage> findByConversationIdOrderByIdDesc(UUID conversationId, Pageable limit);

    void deleteByConversationId(UUID conversationId);
}
