package com.kodika.kodikalab.knowledge;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Temas cercanos entre sí, por clave de tema ({@code CodeforcesTopicTags.canonicalKey}). Sirve para proponer recursos de
 * temas relacionados cuando ninguno cubre directamente el tema de un problema. La relación es simétrica.
 */
final class TopicRelations {
    private static final Map<String, Set<String>> RELATED = new HashMap<>();

    static {
        link("dp", "greedy", "bitmasks", "combinatorics", "divide and conquer", "games", "matrices", "strings");
        link("graphs", "trees", "dfs and similar", "shortest paths", "dsu", "flows");
        link("trees", "dfs and similar", "data structures", "dp");
        link("dfs and similar", "shortest paths");
        link("shortest paths", "flows");
        link("dsu", "data structures");
        link("data structures", "sortings", "hashing");
        link("math", "number theory", "combinatorics", "probabilities", "geometry", "matrices");
        link("number theory", "combinatorics");
        link("combinatorics", "probabilities");
        link("probabilities", "games");
        link("games", "math");
        link("strings", "hashing", "two pointers", "data structures");
        link("binary search", "two pointers", "sortings", "greedy", "divide and conquer");
        link("two pointers", "sortings");
        link("sortings", "greedy");
        link("greedy", "constructive algorithms");
        link("constructive algorithms", "implementation", "math");
        link("implementation", "brute force");
        link("brute force", "bitmasks");
        link("divide and conquer", "sortings");
    }

    private TopicRelations() {
    }

    private static void link(String topic, String... related) {
        for (String other : related) {
            RELATED.computeIfAbsent(topic, key -> new LinkedHashSet<>()).add(other);
            RELATED.computeIfAbsent(other, key -> new LinkedHashSet<>()).add(topic);
        }
    }

    /** Temas cercanos a alguno de los dados, sin incluir los propios. */
    static List<String> relatedTo(List<String> keys) {
        Set<String> related = new LinkedHashSet<>();
        for (String key : keys) {
            related.addAll(RELATED.getOrDefault(key, Set.of()));
        }
        related.removeAll(keys);
        return List.copyOf(related);
    }

    /** Primer tema de {@code keys} al que está ligado {@code related}; {@code null} si ninguno. */
    static String anchor(String related, List<String> keys) {
        Set<String> neighbours = RELATED.getOrDefault(related, Set.of());
        return keys.stream().filter(neighbours::contains).findFirst().orElse(null);
    }
}
