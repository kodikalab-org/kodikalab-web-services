package com.kodika.kodikalab.agent.history;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentConversationRepository extends JpaRepository<AgentConversation, UUID> {
    Page<AgentConversation> findByUserIdOrderByUpdatedAtDescIdDesc(Integer userId, Pageable pageable);

    Optional<AgentConversation> findByIdAndUserId(UUID id, Integer userId);
}
