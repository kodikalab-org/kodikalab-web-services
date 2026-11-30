package com.kodika.kodikalab.teams.studygroup;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record TeamSearchCriteria(String availability, String level, List<String> preferences) {
    private static final Set<String> UNCLEAR = Set.of("?", "depende", "normal", "flexible", "luego",
            "mas tarde", "no se", "ambiguo", "como yo", "mi nivel", "parecido", "adecuado");
    private static final String AVAILABILITY_DETAIL = ".*\\b(lunes|martes|miercoles|jueves|viernes|sabado|sabados|domingo|domingos|"
            + "manana|tarde|noche|semana|monday|tuesday|wednesday|thursday|friday|saturday|sunday|morning|afternoon|evening|"
            + "[0-9]{1,2}:[0-9]{2}|[0-9]{1,2}\\s*(am|pm|h))\\b.*";

    public TeamSearchCriteria {
        availability = clean(availability);
        level = clean(level);
        if (preferences != null && preferences.stream().anyMatch(p -> p == null)) {
            throw new IllegalArgumentException("Las preferencias no pueden contener valores nulos");
        }
        preferences = preferences == null ? List.of() : List.copyOf(preferences);
    }

    public List<String> missing() {
        List<String> result = new ArrayList<>();
        if (availability == null || availability.isEmpty()) {
            result.add("Indica tu disponibilidad o di explícitamente cualquier horario");
        } else if (UNCLEAR.contains(normalize(availability))
                || (!anyAvailability() && !normalize(availability).matches(AVAILABILITY_DETAIL))) {
            result.add("Aclara tu disponibilidad con días, horas o una franja concreta");
        }
        if (level == null || level.isEmpty()) {
            result.add("Indica el nivel que buscas o di explícitamente cualquier nivel");
        } else if (UNCLEAR.contains(normalize(level))) {
            result.add("Aclara el nivel que buscas; no se asumen equivalencias entre niveles");
        }
        if (preferences.stream().anyMatch(p -> p == null || normalize(p).isBlank()
                || UNCLEAR.contains(normalize(p)))) {
            result.add("Aclara las preferencias adicionales o elimínalas indicando sin preferencias");
        }
        return List.copyOf(result);
    }

    public boolean bounded() {
        return (availability == null || availability.length() <= 150)
                && (level == null || level.length() <= 50) && preferences.size() <= 5
                && preferences.stream().allMatch(p -> p != null && p.length() <= 80);
    }

    public boolean anyAvailability() {
        return Set.of("cualquier horario", "sin restricciones de horario").contains(normalize(availability));
    }

    public boolean anyLevel() {
        return Set.of("cualquier nivel", "sin restricciones de nivel").contains(normalize(level));
    }

    public static String normalize(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).strip().replaceAll("\\s+", " ");
    }

    private static String clean(String text) {
        return text == null ? null : text.strip().replaceAll("[\\r\\n\\t]+", " ");
    }
}
