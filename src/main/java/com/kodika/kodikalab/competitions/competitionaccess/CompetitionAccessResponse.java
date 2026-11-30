package com.kodika.kodikalab.competitions.competitionaccess;

/** Resultado de validar la clave: {@code hasAccess} es siempre {@code true} cuando la respuesta es 200. */
public record CompetitionAccessResponse(Integer competitionId, boolean hasAccess) {
}
