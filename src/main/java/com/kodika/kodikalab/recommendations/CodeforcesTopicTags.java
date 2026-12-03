package com.kodika.kodikalab.recommendations;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Codeforces clasifica con etiquetas en inglés y el catálogo de KodikaLab usa nombres libres, casi siempre en español.
 * La comparación ignora mayúsculas y tildes; un nombre que ya es una etiqueta también coincide.
 */
public final class CodeforcesTopicTags {
    /** Etiqueta de Codeforces y sus nombres en español; el primero es el que se muestra. */
    private static final Map<String, List<String>> NAMES = new LinkedHashMap<>();
    static {
        NAMES.put("graphs", List.of("Grafos"));
        NAMES.put("dp", List.of("Programación dinámica"));
        NAMES.put("trees", List.of("Árboles"));
        NAMES.put("strings", List.of("Cadenas"));
        NAMES.put("math", List.of("Matemáticas", "Matemática"));
        NAMES.put("number theory", List.of("Teoría de números"));
        NAMES.put("combinatorics", List.of("Combinatoria"));
        NAMES.put("geometry", List.of("Geometría"));
        NAMES.put("greedy", List.of("Algoritmos voraces", "Voraces", "Voraz"));
        NAMES.put("binary search", List.of("Búsqueda binaria"));
        NAMES.put("sortings", List.of("Ordenamiento", "Ordenación"));
        NAMES.put("data structures", List.of("Estructuras de datos"));
        NAMES.put("brute force", List.of("Fuerza bruta"));
        NAMES.put("implementation", List.of("Implementación"));
        NAMES.put("constructive algorithms", List.of("Algoritmos constructivos", "Constructivos"));
        NAMES.put("two pointers", List.of("Dos punteros"));
        NAMES.put("bitmasks", List.of("Máscaras de bits", "Manipulación de bits"));
        NAMES.put("dsu", List.of("Conjuntos disjuntos", "Union-Find"));
        NAMES.put("shortest paths", List.of("Caminos más cortos", "Caminos mínimos"));
        NAMES.put("dfs and similar", List.of("Recorridos de grafos", "DFS", "BFS"));
        NAMES.put("probabilities", List.of("Probabilidad", "Probabilidades"));
        NAMES.put("divide and conquer", List.of("Divide y vencerás"));
        NAMES.put("hashing", List.of("Hash"));
        NAMES.put("games", List.of("Teoría de juegos", "Juegos"));
        NAMES.put("flows", List.of("Flujos", "Flujo en redes"));
        NAMES.put("matrices", List.of("Matrices"));
    }

    private CodeforcesTopicTags() {
    }

    public static boolean matches(String topic, List<String> tags) {
        String wanted = fold(topic);
        return tags.stream().anyMatch(tag -> fold(tag).equals(wanted)
                || NAMES.getOrDefault(tag.toLowerCase(Locale.ROOT), List.of()).stream()
                        .anyMatch(name -> fold(name).equals(wanted)));
    }

    /**
     * Clave estable de un tema: la etiqueta de Codeforces si el nombre (en inglés o en español) la tiene, y el nombre
     * sin tildes ni mayúsculas si no. Sirve para comparar los temas de un problema con los de un recurso.
     */
    public static String canonicalKey(String topic) {
        String wanted = fold(topic);
        for (Map.Entry<String, List<String>> entry : NAMES.entrySet()) {
            if (entry.getKey().equals(wanted) || entry.getValue().stream().anyMatch(name -> fold(name).equals(wanted))) {
                return entry.getKey();
            }
        }
        return wanted;
    }

    /** Nombre en español de una etiqueta; si no se conoce, la etiqueta tal cual. */
    public static String label(String tag) {
        List<String> names = NAMES.get(tag.toLowerCase(Locale.ROOT));
        return names == null ? tag : names.getFirst();
    }

    public static String fold(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
