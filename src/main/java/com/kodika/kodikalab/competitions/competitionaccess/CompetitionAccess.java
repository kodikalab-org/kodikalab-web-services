package com.kodika.kodikalab.competitions.competitionaccess;

import com.kodika.kodikalab.competitions.competition.Competition;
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
import lombok.Getter;
import lombok.Setter;

/**
 * Tabla {@code competencia_acceso} (extensión aprobada): el usuario que validó la clave de una competencia
 * PRIVADO_PASS. Una concesión por (competencia, usuario).
 */
@Entity
@Table(name = "competencia_acceso", uniqueConstraints =
        @UniqueConstraint(name = "uq_competencia_acceso", columnNames = {"competencia_id", "usuario_id"}))
@Getter
@Setter
public class CompetitionAccess {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competencia_id", nullable = false)
    private Competition competition;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false)
    private User user;

    @Column(name = "concedido_en", nullable = false, columnDefinition = "timestamp with time zone")
    private OffsetDateTime grantedAt;
}
