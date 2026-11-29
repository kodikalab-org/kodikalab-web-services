package com.kodika.kodikalab.agent.app.tools;

import com.kodika.kodikalab.agent.app.dto.ProblemInfo;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.agent.app.tools.ToolOutcome.Status;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Java ofrece candidatos con una clave, el modelo elige y Java comprueba que sean de esa lista. Las propuestas por
 * defecto quedan en pantalla desde el inicio. En un plan de concurso la etapa de cada candidato la fija Java.
 */
final class CandidateSelection {
    private static final int MAX_MODEL_REASON = 200;
    private static final int MAX_PER_STAGE = 2;

    private CandidateSelection() {
    }

    /**
     * Shows the default picks and keeps the candidates for this message.
     *
     * @param defaults cards that are also among the candidates
     * @return one line per candidate for the model, without links
     */
    static List<String> offer(ResponseData data, List<ProblemInfo> defaults, List<ProblemInfo> candidates) {
        data.setProblems(defaults);
        Map<String, ProblemInfo> keyed = new LinkedHashMap<>();
        List<String> lines = new ArrayList<>();
        for (ProblemInfo card : candidates) {
            String key = "C" + (keyed.size() + 1);
            keyed.put(key, card);
            lines.add(String.join(" | ", key, card.topic(),
                    card.difficulty() == null ? "sin dificultad" : card.difficulty(), card.title(), card.source())
                    + (card.stage() == null ? "" : " | " + card.stage()));
        }
        data.offerCandidates(keyed, keyed.entrySet().stream().filter(entry -> defaults.contains(entry.getValue()))
                .map(Map.Entry::getKey).collect(Collectors.toCollection(LinkedHashSet::new)));
        return lines;
    }

    static ToolOutcome select(ResponseData data, List<ProblemSelection> selections) {
        Map<String, ProblemInfo> candidates = data.candidates();
        if (candidates.isEmpty()) {
            return ToolOutcome.of(Status.DENIED, "No hay candidatos: primero hay que pedir las recomendaciones");
        }
        Map<String, String> chosen = new HashMap<>();
        Map<String, Integer> perStage = new HashMap<>();
        List<String> rejected = new ArrayList<>();
        for (ProblemSelection selection : selections == null ? List.<ProblemSelection>of() : selections) {
            String key = selection == null || selection.key() == null ? ""
                    : selection.key().strip().toUpperCase(Locale.ROOT);
            ProblemInfo card = candidates.get(key);
            if (card == null) {
                rejected.add(key);
            } else if (!chosen.containsKey(key)) {
                if (card.stage() != null && perStage.merge(card.stage(), 1, Integer::sum) > MAX_PER_STAGE) {
                    rejected.add(key);
                } else {
                    chosen.put(key, shortened(selection.reason()));
                }
            }
        }
        if (chosen.isEmpty()) {
            return new ToolOutcome(Status.DENIED, "Ninguna clave es un candidato; se mantienen las propuestas por "
                    + "defecto", rejected);
        }
        // A contest stage the model skipped keeps Java's picks, so the plan stays complete.
        Set<String> stagesChosen = chosen.keySet().stream().map(key -> candidates.get(key).stage())
                .filter(Objects::nonNull).collect(Collectors.toSet());
        data.defaultKeys().stream()
                .filter(key -> candidates.get(key).stage() != null
                        && !stagesChosen.contains(candidates.get(key).stage()))
                .forEach(key -> chosen.put(key, ""));
        data.setProblems(candidates.entrySet().stream().filter(entry -> chosen.containsKey(entry.getKey()))
                .map(entry -> explained(entry.getValue(), chosen.get(entry.getKey()))).toList());
        return new ToolOutcome(Status.OK, rejected.isEmpty() ? "Selección preparada"
                : "Selección preparada sin las claves del detalle: no son candidatos o superan " + MAX_PER_STAGE
                        + " por etapa", rejected);
    }

    /** The card keeps Java's data and reason; the model only adds its short explanation. */
    private static ProblemInfo explained(ProblemInfo card, String why) {
        return why.isEmpty() ? card : new ProblemInfo(card.problemId(), card.title(), card.url(), card.topic(),
                card.difficulty(), card.reason() + " " + why, card.source(), card.stage());
    }

    private static String shortened(String reason) {
        String text = reason == null ? "" : reason.strip().replaceAll("\\s+", " ");
        return text.substring(0, Math.min(text.length(), MAX_MODEL_REASON));
    }
}
