package com.kodika.kodikalab.competitions.competitionaccess;

/** La clave enviada no coincide con la de la competencia. Se responde 403 con {@link #CODE}. */
public class ContestKeyInvalidException extends RuntimeException {
    public static final String CODE = "CONTEST_KEY_INVALID";

    public ContestKeyInvalidException() {
        super("La clave de acceso es incorrecta");
    }
}
