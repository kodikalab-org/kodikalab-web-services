package com.kodika.kodikalab.teams.error;

/** Excepción de equipos que además del mensaje lleva un {@link TeamsErrorCode} estable. */
public interface CodedException {

    TeamsErrorCode errorCode();
}
