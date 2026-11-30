package com.kodika.kodikalab.competitions.competitionaccess;

/** El practicante aún no validó la clave de una competencia PRIVADO_PASS. Se responde 403 con {@link #CODE}. */
public class ContestKeyRequiredException extends RuntimeException {
    public static final String CODE = "CONTEST_KEY_REQUIRED";

    public ContestKeyRequiredException() {
        super("Esta competencia es privada: ingresa la clave de acceso para continuar");
    }
}
