package com.kodika.kodikalab.agent.app.dto;

import java.util.List;

/**
 * Tarjeta de un grupo sugerido (US-15). {@code differences} explica qué criterios no cumple; vacía significa
 * coincidencia exacta. {@code maxCapacity}, {@code activeMembers} y {@code full} se calculan como en {@code GET /teams}.
 */
public record TeamMatchInfo(Integer groupId, String name, String expectedLevel, String sessionSchedule,
                            Integer maxCapacity, long activeMembers, boolean full, List<String> differences) {
    public TeamMatchInfo {
        differences = differences == null ? List.of() : List.copyOf(differences);
    }
}
