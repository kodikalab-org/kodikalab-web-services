package com.kodika.kodikalab.competitions.competitionaccess;

import com.kodika.kodikalab.competitions.competition.Competition;
import com.kodika.kodikalab.users.User;
import java.util.Set;

/** Acceso a competencias PRIVADO_PASS: el practicante valida la clave una vez y queda registrado. */
public interface CompetitionAccessService {
    /**
     * Valida la clave y registra la concesión (idempotente). Un practicante debe ser integrante ACTIVO del grupo; el
     * coach responsable no necesita clave. Lanza {@link ContestKeyInvalidException} si la clave no coincide.
     */
    CompetitionAccessResponse grant(Integer competitionId, AccessKeyRequest request);

    /** Lanza {@link ContestKeyRequiredException} si es PRIVADO_PASS y el practicante no tiene concesión. */
    void requireAccess(Competition competition, User user);

    /** Igual que {@link #requireAccess(Competition, User)} buscando la competencia por id. */
    void requireAccess(Integer competitionId, User user);

    /** Ids de las competencias cuya clave ya validó el usuario. */
    Set<Integer> grantedCompetitionIds(User user);
}
