package com.kodika.kodikalab.agent.history;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * Mensaje de una conversación. {@code payload} guarda la respuesta estructurada completa del asistente (tarjetas,
 * gráficos, navegación) para que la interfaz pueda volver a dibujarla; en los mensajes del usuario es nulo.
 */
@Entity
@Table(name = "mensaje_agente",
        indexes = @Index(name = "idx_mensaje_agente_conversacion", columnList = "conversacion_id, id"))
@Getter
@Setter
public class AgentMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversacion_id", nullable = false)
    private AgentConversation conversation;

    @Enumerated(EnumType.STRING)
    @Column(name = "rol", nullable = false, length = 20)
    private MessageRole role;

    @Column(name = "contenido", nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "payload", columnDefinition = "text")
    private String payload;

    @Column(name = "creado_en", nullable = false, columnDefinition = "timestamp with time zone")
    private OffsetDateTime createdAt;
}
