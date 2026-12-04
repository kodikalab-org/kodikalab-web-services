package com.kodika.kodikalab.competitions.bibliography;

import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblem;
import com.kodika.kodikalab.users.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/**
 * Tabla {@code bibliografia_problema} (extensión aprobada, US-20): enlace a material de apoyo que el coach asocia a un
 * problema asignado. {@code documento_id} apunta, si corresponde, a un recurso de la biblioteca (sin llave foránea: los
 * documentos viven en la tabla vectorial). UNIQUE(competencia_problema_id, enlace).
 */
@Entity
@Table(name = "bibliografia_problema", uniqueConstraints =
        @UniqueConstraint(name = "uq_bibliografia_problema", columnNames = {"competencia_problema_id", "enlace"}))
@Getter
@Setter
public class ProblemBibliography {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competencia_problema_id", nullable = false)
    private CompetitionProblem competitionProblem;

    @Column(name = "titulo", nullable = false, length = 200)
    private String title;

    @Column(name = "enlace", nullable = false, length = 500)
    private String url;

    @Column(name = "documento_id")
    private UUID documentId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "creado_por", nullable = false)
    private User createdBy;

    @Column(name = "creado_en", nullable = false, columnDefinition = "timestamp with time zone")
    private OffsetDateTime createdAt;
}
