package com.kodika.kodikalab.knowledge.dto;

/** OK: hay recursos directos. NO_DIRECT_MATCH: solo temas relacionados (o nada). UNAVAILABLE: falta el contexto del problema. */
public enum ResourcesStatus {
    OK,
    NO_DIRECT_MATCH,
    UNAVAILABLE
}
