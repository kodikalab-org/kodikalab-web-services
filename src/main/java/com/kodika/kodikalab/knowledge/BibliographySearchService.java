package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.knowledge.dto.BibliographySearchResponse;
import com.kodika.kodikalab.knowledge.dto.BibliographySearchResponse.Match;
import com.kodika.kodikalab.knowledge.dto.BibliographySearchResponse.Suggestion;
import com.kodika.kodikalab.knowledge.dto.BibliographySearchStatus;
import com.kodika.kodikalab.problems.problem.ProblemService;
import com.kodika.kodikalab.problems.problem.dto.ProblemSummary;
import com.kodika.kodikalab.problems.problemtopic.ProblemTopicService;
import com.kodika.kodikalab.problems.problemtopic.dto.ProblemTopicData;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * US-20: busca en la biblioteca material para la bibliografía de un reto. Una coincidencia directa es un recurso cuyo
 * título, archivo o tema contiene lo buscado. Sin coincidencia directa, sugiere material de temas relacionados (si lo
 * buscado es un tema conocido) o que menciona lo buscado en su contenido. Un nombre que no existe no devuelve nada: la
 * búsqueda semántica libre no se usa aquí porque podría proponer material sin relación. Sin transacciones.
 */
@Service
public class BibliographySearchService {
    static final int LIMIT = 10;
    static final int MIN_QUERY = 2;
    static final int MAX_QUERY = 100;

    private final CurrentUserResolver currentUser;
    private final ProblemService problems;
    private final ProblemTopicService problemTopics;
    private final KnowledgeSearchService search;
    private final KnowledgeRepository repository;

    public BibliographySearchService(CurrentUserResolver currentUser, ProblemService problems,
                                     ProblemTopicService problemTopics, KnowledgeSearchService search,
                                     KnowledgeRepository repository) {
        this.currentUser = currentUser;
        this.problems = problems;
        this.problemTopics = problemTopics;
        this.search = search;
        this.repository = repository;
    }

    /** El reto para el que se busca: título del problema y sus temas por clave. */
    private record Challenge(String title, Map<String, String> topics) {
        String describe() {
            if (title == null) {
                return "";
            }
            return " El reto es «" + title + "»" + (topics.isEmpty() ? "."
                    : ", de " + String.join(", ", topics.values().stream().map(t -> "«" + t + "»").toList()) + ".");
        }
    }

    /** @param problemId problema del catálogo del reto que se está preparando; opcional. */
    public BibliographySearchResponse search(String query, Integer problemId) {
        User user = currentUser.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO || user.getRole() != Role.COACH) {
            throw new ForbiddenException("Solo un coach activo puede buscar bibliografía");
        }
        String text = query == null ? "" : query.strip();
        if (text.length() < MIN_QUERY || text.length() > MAX_QUERY) {
            throw new FieldValidationException("Los criterios de búsqueda deben corregirse",
                    Map.of("q", "La búsqueda debe tener entre " + MIN_QUERY + " y " + MAX_QUERY + " caracteres"));
        }
        Challenge challenge = challenge(problemId);
        List<StoredDocument> documents = repository.listDocuments(KnowledgeType.RECURSO);
        List<Match> direct = documents.stream().filter(document -> matches(document, text)).limit(LIMIT)
                .map(document -> new Match(document.documentId(), document.title(), document.source(),
                        document.topics(), KnowledgeSearchService.name(document.difficulty())))
                .toList();
        if (!direct.isEmpty()) {
            return new BibliographySearchResponse(text, BibliographySearchStatus.OK, direct, List.of(), null);
        }
        Map<String, Suggestion> related = new LinkedHashMap<>();
        String key = CodeforcesTopicTags.canonicalKey(text);
        if (!TopicRelations.relatedTo(List.of(key)).isEmpty() || challenge.topics().containsKey(key)) {
            relatedByTopic(documents, text, key, challenge, related);
        } else {
            mentioned(text, challenge, related);
        }
        if (related.isEmpty()) {
            return new BibliographySearchResponse(text, BibliographySearchStatus.NOT_FOUND, List.of(), List.of(),
                    "La búsqueda no pudo completarse: no hay recursos para «" + text
                            + "». Revisa el nombre e inténtalo de nuevo.");
        }
        return new BibliographySearchResponse(text, BibliographySearchStatus.RELATED, List.of(),
                related.values().stream().limit(LIMIT).toList(),
                "No hay coincidencias directas para «" + text + "». Estos materiales son sugerencias relacionadas.");
    }

    /** Título de un recurso de la biblioteca, si existe. */
    public Optional<String> libraryTitle(String documentId) {
        return repository.findDocument(documentId).filter(document -> document.type() == KnowledgeType.RECURSO)
                .map(StoredDocument::title);
    }

    private Challenge challenge(Integer problemId) {
        if (problemId == null) {
            return new Challenge(null, Map.of());
        }
        ProblemSummary problem = problems.findSummariesByIds(List.of(problemId)).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("El problema no existe"));
        Map<String, String> topics = new LinkedHashMap<>();
        for (ProblemTopicData topic : problemTopics.findTopicsByProblemIds(Set.of(problemId))) {
            topics.putIfAbsent(CodeforcesTopicTags.canonicalKey(topic.topicName()), topic.topicName());
        }
        return new Challenge(problem.title(), topics);
    }

    private static boolean matches(StoredDocument document, String query) {
        String key = CodeforcesTopicTags.canonicalKey(query);
        if (document.topics().stream().anyMatch(topic -> CodeforcesTopicTags.canonicalKey(topic).equals(key))) {
            return true;
        }
        String haystack = CodeforcesTopicTags.fold(
                document.title() + " " + document.source() + " " + String.join(" ", document.topics()));
        List<String> words = Arrays.stream(CodeforcesTopicTags.fold(query).split("[^\\p{L}\\p{N}+#]+"))
                .filter(word -> !word.isEmpty()).toList();
        return !words.isEmpty() && words.stream().allMatch(haystack::contains);
    }

    /** Lo buscado es un tema conocido sin material propio: temas cercanos a él y, además, los temas del reto. */
    private void relatedByTopic(List<StoredDocument> documents, String query, String key, Challenge challenge,
                                Map<String, Suggestion> related) {
        List<String> near = TopicRelations.relatedTo(List.of(key));
        for (StoredDocument document : documents) {
            for (String topic : document.topics()) {
                String topicKey = CodeforcesTopicTags.canonicalKey(topic);
                String reason = null;
                if (near.contains(topicKey)) {
                    reason = "«" + topic + "» es un tema cercano a «" + query + "», lo que buscaste: sirve de base o "
                            + "de apoyo, pero no lo trata directamente.";
                } else if (challenge.topics().containsKey(topicKey)) {
                    reason = "No trata «" + query + "», pero cubre «" + topic + "», un tema de este reto.";
                }
                if (reason != null) {
                    related.put(document.documentId(), new Suggestion(document.documentId(), document.title(),
                            document.source(), document.topics(),
                            KnowledgeSearchService.name(document.difficulty()), topic, reason + challenge.describe()));
                    break;
                }
            }
        }
    }

    /** Lo buscado no nombra ningún recurso ni tema: solo cuenta el material cuyo texto lo menciona. */
    private void mentioned(String query, Challenge challenge, Map<String, Suggestion> related) {
        for (KnowledgeHit hit : search.mentions(query, KnowledgeFilter.of(KnowledgeType.RECURSO), LIMIT)) {
            String topic = hit.topics().isEmpty() ? null : hit.topics().get(0);
            related.put(hit.documentId(), new Suggestion(hit.documentId(), hit.title(), hit.source(), hit.topics(),
                    KnowledgeSearchService.name(hit.difficulty()), topic, "Su contenido menciona «" + query
                            + "», aunque ni su título ni sus temas lo nombran." + challenge.describe()));
        }
    }
}
