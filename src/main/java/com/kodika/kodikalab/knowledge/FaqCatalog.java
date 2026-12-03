package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.knowledge.dto.FaqResult;
import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Las preguntas frecuentes versionadas en {@code src/main/resources/knowledge/faq/*.md}: un archivo por tema, una
 * pregunta por encabezado {@code ##} y su respuesta debajo. Es la fuente que {@link FaqIndexer} indexa y, si ni la base
 * ni los embeddings están disponibles, también responde por coincidencia de palabras.
 */
@Component
public class FaqCatalog {
    static final String PATTERN = "classpath*:knowledge/faq/*.md";

    /** Un archivo de preguntas frecuentes con sus entradas. */
    public record FaqFile(String name, String content, List<FaqEntry> entries) {
    }

    /** Una pregunta con su respuesta. */
    public record FaqEntry(String question, String answer) {
        /** Texto que se indexa: la pregunta y su respuesta. */
        public String text() {
            return "Pregunta: " + question + "\nRespuesta: " + answer;
        }
    }

    public List<FaqFile> files() {
        try {
            List<FaqFile> files = new ArrayList<>();
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(PATTERN)) {
                String name = "faq/" + resource.getFilename();
                files.add(parse(name, resource.getContentAsString(StandardCharsets.UTF_8)));
            }
            files.sort(Comparator.comparing(FaqFile::name));
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudieron leer las preguntas frecuentes", e);
        }
    }

    static FaqFile parse(String name, String content) {
        List<FaqEntry> entries = new ArrayList<>();
        String question = null;
        StringBuilder answer = new StringBuilder();
        for (String line : content.replace("\r\n", "\n").split("\n")) {
            if (line.startsWith("## ")) {
                add(entries, question, answer);
                question = line.substring(3).strip();
                answer = new StringBuilder();
            } else if (question != null) {
                answer.append(line).append('\n');
            }
        }
        add(entries, question, answer);
        return new FaqFile(name, content, entries);
    }

    private static void add(List<FaqEntry> entries, String question, StringBuilder answer) {
        if (question != null && !question.isBlank() && !answer.toString().isBlank()) {
            entries.add(new FaqEntry(question, answer.toString().strip()));
        }
    }

    /** Coincidencia de palabras (sin tildes ni mayúsculas): último recurso cuando no hay base ni embeddings. */
    public List<FaqResult> keywordSearch(String query, int limit) {
        Set<String> wanted = words(query);
        if (wanted.isEmpty()) {
            return List.of();
        }
        List<FaqResult> results = new ArrayList<>();
        for (FaqFile file : files()) {
            for (FaqEntry entry : file.entries()) {
                Set<String> have = words(entry.question() + " " + entry.answer());
                Set<String> inQuestion = words(entry.question());
                long hits = wanted.stream().filter(have::contains).count();
                long questionHits = wanted.stream().filter(inQuestion::contains).count();
                // Las palabras de la pregunta pesan el doble que las de la respuesta.
                double score = (double) (hits + questionHits) / (2 * wanted.size());
                if (hits >= 2 && (double) hits / wanted.size() >= 0.5 || wanted.size() == 1 && hits == 1) {
                    results.add(new FaqResult(entry.question(), entry.answer(), file.name(), score));
                }
            }
        }
        results.sort(Comparator.comparingDouble(FaqResult::score).reversed());
        return results.stream().limit(limit).toList();
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>();
        Arrays.stream(CodeforcesTopicTags.fold(text).split("[^a-z0-9]+")).filter(word -> word.length() > 2)
                .forEach(words::add);
        return words;
    }
}
