package com.kodika.kodikalab.agent.history;

import com.kodika.kodikalab.users.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** Conversación de una persona con el asistente de IA. El identificador es el {@code conversationId} del chat. */
@Entity
@Table(name = "conversacion_agente",
        indexes = @Index(name = "idx_conversacion_agente_usuario", columnList = "usuario_id, actualizado_en"))
@Getter
@Setter
public class AgentConversation {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false)
    private User user;

    @Column(name = "titulo", nullable = false, length = 120)
    private String title;

    @Column(name = "creado_en", nullable = false, columnDefinition = "timestamp with time zone")
    private OffsetDateTime createdAt;

    @Column(name = "actualizado_en", nullable = false, columnDefinition = "timestamp with time zone")
    private OffsetDateTime updatedAt;
}
