package com.kodika.kodikalab.teams.error;

/** Códigos estables que el cliente usa para distinguir fallos de grupos y membresías sin leer el mensaje. */
public enum TeamsErrorCode {
    /** El grupo alcanzó su cupo máximo. */
    GROUP_FULL,
    /** El practicante ya es integrante activo del grupo. */
    ALREADY_MEMBER,
    /** El practicante ya tiene una solicitud abierta (pendiente o con aclaración). */
    REQUEST_PENDING,
    /** El practicante fue expulsado y no puede volver a ingresar. */
    MEMBER_EXPELLED,
    /** El grupo es un borrador o está archivado, así que no recibe ingresos ni solicitudes. */
    GROUP_NOT_JOINABLE,
    /** Se pidió salir de un grupo del que el practicante no es integrante activo. */
    NOT_ACTIVE_MEMBER,
    /** Se pidió un cupo menor que los integrantes activos. */
    CAPACITY_BELOW_MEMBERS
}
