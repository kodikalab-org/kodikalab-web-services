package com.kodika.kodikalab.teams.studygroup;

import java.time.LocalTime;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class TeamSearchMatcher {
    private static final Map<String, String> DAYS = Map.of(
            "lunes|lun|monday", "lun", "martes|mar|tuesday", "mar",
            "miercoles|mie|wednesday", "mie", "jueves|jue|thursday", "jue",
            "viernes|vie|friday", "vie", "sabados?|sab|saturday", "sab",
            "domingos?|dom|sunday", "dom");
    private static final Pattern TIME = Pattern.compile("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)");
    private static final Pattern NEGATION = Pattern.compile("\\b(no|sin|excepto|not|without)\\b");

    private TeamSearchMatcher() { }

    static boolean sameLevel(String wanted, String actual) {
        return !level(wanted).isEmpty() && level(wanted).equals(level(actual));
    }

    private static String level(String text) {
        return TeamSearchCriteria.normalize(text).replaceFirst("^nivel\\s+", "")
                .replaceAll("\\bdiv\\s+(\\d+)\\b", "div$1");
    }

    static boolean sameSchedule(String wanted, String actual) {
        String left = days(wanted);
        String right = days(actual);
        if (left.isBlank() || right.isBlank()) return false;
        Schedule a = schedule(left);
        Schedule b = schedule(right);
        // Se equiparan representaciones del mismo horario, no solapamientos ni franjas inferidas.
        return a != null && a.equals(b);
    }

    static boolean hasScheduleDetail(String text) {
        String value = days(text);
        return value.matches(".*\\b(lun|mar|mie|jue|vie|sab|dom|manana|tarde|noche|morning|afternoon|evening|semana)\\b.*")
                || TIME.matcher(value).find();
    }

    private static String days(String text) {
        String value = TeamSearchCriteria.normalize(text);
        for (var entry : DAYS.entrySet()) value = value.replaceAll("\\b(" + entry.getKey() + ")\\b", entry.getValue());
        return value.replaceAll("(?<![\\d:])([01]?\\d|2[0-3])\\s*(a|hasta|-)\\s*([01]?\\d|2[0-3])(?![\\d:])", "$1:00 a $3:00");
    }

    private static Schedule schedule(String value) {
        Set<String> days = new HashSet<>();
        for (String day : DAYS.values()) {
            if (Pattern.compile("\\b" + day + "\\b").matcher(value).find()) days.add(day);
        }
        var times = TIME.matcher(value).results()
                .map(m -> LocalTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)))).toList();
        if (times.size() != 0 && (times.size() != 2 || !times.getFirst().isBefore(times.getLast()))) return null;
        String remainder = TIME.matcher(value).replaceAll(" ")
                .replaceAll("\\b(lun|mar|mie|jue|vie|sab|dom|de|a|y|e|el|los|la|las|por|on|and|from|to|hasta)\\b", " ")
                .replaceAll("[,./\\-–]", " ").strip().replaceAll("\\s+", " ");
        if (!remainder.isEmpty() && !Set.of("manana", "tarde", "noche").contains(remainder)) return null;
        if (days.isEmpty() && times.isEmpty() && remainder.isEmpty()) return null;
        return new Schedule(Set.copyOf(days), times.isEmpty() ? null : times.getFirst(),
                times.isEmpty() ? null : times.getLast(), remainder);
    }

    static boolean mentionsPreference(String preference, String name, String description) {
        String wanted = TeamSearchCriteria.normalize(preference);
        wanted = wanted.replaceFirst("^(?:para\\s+)?(?:practicar|aprender|entrenar|estudiar|trabajar)(?:\\s+con|\\s+sobre)?\\s+", "");
        boolean negativeWanted = wanted.startsWith("sin ") || wanted.startsWith("no ");
        String term = negativeWanted ? wanted.substring(wanted.indexOf(' ') + 1) : wanted;
        if (term.isBlank()) return false;
        var phrase = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])");
        for (String field : new String[] {name, description}) {
            for (String clause : TeamSearchCriteria.normalize(field).split("[.;!?\\n]")) {
                var found = phrase.matcher(clause);
                while (found.find()) {
                    boolean negative = NEGATION.matcher(clause.substring(0, found.start())).find();
                    if (negative == negativeWanted) return true;
                }
            }
        }
        return false;
    }

    private record Schedule(Set<String> days, LocalTime start, LocalTime end, String period) { }
}
