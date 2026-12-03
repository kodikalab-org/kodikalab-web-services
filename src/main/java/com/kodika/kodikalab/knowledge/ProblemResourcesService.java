package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.assignments.AssignedProblemsService;
import com.kodika.kodikalab.assignments.dto.AssignedProblemResponse;
import com.kodika.kodikalab.assignments.dto.AssignedProblemsQuery;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.AssignmentView;
import com.kodika.kodikalab.knowledge.dto.RelatedResource;
import com.kodika.kodikalab.knowledge.dto.ResourceResult;
import com.kodika.kodikalab.knowledge.dto.ResourcesForProblemResponse;
import com.kodika.kodikalab.knowledge.dto.ResourcesForProblemResponse.ProblemContext;
import com.kodika.kodikalab.knowledge.dto.ResourcesStatus;
import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Recursos académicos de un problema asignado. Identifica el tema y el nivel del problema, busca los recursos que
 * cubren su tema en un nivel cercano ({@code direct}) y, solo si no hay ninguno, propone recursos de temas relacionados
 * explicando la relación ({@code related}). El acceso lo decide {@link AssignedProblemsService}: practicante ACTIVO del
 * equipo o coach responsable.
 */
@Service
public class ProblemResourcesService {
    static final int LIMIT = 5;

    private final AssignedProblemsService assignedProblems;
    private final CompetitionProblemService competitionProblems;
    private final KnowledgeSearchService search;
    private final KnowledgeRepository repository;
    private final KnowledgeProperties properties;

    public ProblemResourcesService(AssignedProblemsService assignedProblems,
                                   CompetitionProblemService competitionProblems, KnowledgeSearchService search,
                                   KnowledgeRepository repository, KnowledgeProperties properties) {
        this.assignedProblems = assignedProblems;
        this.competitionProblems = competitionProblems;
        this.search = search;
        this.repository = repository;
        this.properties = properties;
    }

    /**
     * @param teamId equipo desde el que se consulta; si falta, se toma el de la asignación. Siempre se exige que quien
     *               consulta pertenezca a ese equipo (practicante ACTIVO) o sea su coach.
     */
    public ResourcesForProblemResponse forProblem(Integer competitionProblemId, Integer teamId) {
        AssignmentView view = competitionProblems.findViewById(competitionProblemId)
                .orElseThrow(() -> new NotFoundException("La asignación no existe"));
        if (teamId != null && !teamId.equals(view.teamId())) {
            throw new NotFoundException("La asignación no pertenece a ese equipo");
        }
        AssignedProblemResponse.ProblemInfo problem = assignedProblems.list(new AssignedProblemsQuery(view.teamId(),
                        view.competitionId(), null, null, null, null, null, null)).items().stream()
                .filter(item -> competitionProblemId.equals(item.competitionProblemId()))
                .map(AssignedProblemResponse::problem).findFirst()
                .orElseThrow(() -> new NotFoundException("La asignación no existe"));

        Optional<DifficultyLevel> level = DifficultyLevel.fromProblemDifficulty(problem.difficultyRating());
        List<String> topicNames = problem.topics();
        ProblemContext context = new ProblemContext(problem.title(), topicNames, level.map(Enum::name).orElse(null));
        if (topicNames.isEmpty()) {
            return new ResourcesForProblemResponse(context, List.of(), List.of(), ResourcesStatus.UNAVAILABLE,
                    "El problema no tiene temas registrados, así que no se pueden buscar recursos relacionados");
        }

        Map<String, String> labelByKey = new LinkedHashMap<>();
        topicNames.forEach(name -> labelByKey.putIfAbsent(CodeforcesTopicTags.canonicalKey(name), name));
        List<String> keys = List.copyOf(labelByKey.keySet());
        List<DifficultyLevel> levels = level.map(this::window).orElse(List.of());
        String query = String.join(" ", topicNames);

        List<ResourceResult> direct = find(query, keys, levels).stream().map(KnowledgeSearchService::result).toList();
        List<RelatedResource> related = List.of();
        if (direct.isEmpty()) {
            related = related(query, keys, levels, labelByKey);
        }
        String message = level.isEmpty()
                ? "El nivel del problema no está disponible: los recursos no se filtraron por nivel" : null;
        if (direct.isEmpty() && related.isEmpty()) {
            message = "No hay recursos cargados para este tema todavía";
        }
        return new ResourcesForProblemResponse(context, direct, related,
                direct.isEmpty() ? ResourcesStatus.NO_DIRECT_MATCH : ResourcesStatus.OK, message);
    }

    private List<RelatedResource> related(String query, List<String> keys, List<DifficultyLevel> levels,
                                          Map<String, String> labelByKey) {
        List<String> relatedKeys = TopicRelations.relatedTo(keys);
        if (relatedKeys.isEmpty()) {
            return List.of();
        }
        List<RelatedResource> related = new ArrayList<>();
        for (KnowledgeHit hit : find(query, relatedKeys, levels)) {
            int at = indexOfAny(hit.topicKeys(), relatedKeys);
            String relatedKey = hit.topicKeys().get(at);
            String relatedLabel = at < hit.topics().size() ? hit.topics().get(at) : CodeforcesTopicTags.label(relatedKey);
            String problemLabel = labelByKey.get(TopicRelations.anchor(relatedKey, keys));
            related.add(new RelatedResource(hit.documentId(), hit.title(), hit.source(), hit.topics(),
                    KnowledgeSearchService.name(hit.difficulty()), hit.page(),
                    KnowledgeChunker.snippet(hit.content(), 240), KnowledgeSearchService.round(hit.score()),
                    relatedLabel, "«" + relatedLabel + "» es un tema cercano a «" + problemLabel
                            + "», el de este problema: aporta ideas de base o de apoyo, pero este material no trata "
                            + "directamente «" + problemLabel + "»."));
        }
        return related;
    }

    private static int indexOfAny(List<String> topicKeys, List<String> wanted) {
        for (int i = 0; i < topicKeys.size(); i++) {
            if (wanted.contains(topicKeys.get(i))) {
                return i;
            }
        }
        throw new IllegalStateException("A related resource must share a topic with the filter");
    }

    /** Recursos que cubren alguno de los temas en los niveles dados: primero los hallados por pertinencia, luego el resto. */
    private List<KnowledgeHit> find(String query, List<String> keys, List<DifficultyLevel> levels) {
        KnowledgeFilter filter = new KnowledgeFilter(List.of(KnowledgeType.RECURSO), keys, levels);
        List<KnowledgeHit> found = new ArrayList<>(search.rank(query, filter, LIMIT, 0, true));
        for (StoredDocument document : repository.listDocuments(KnowledgeType.RECURSO)) {
            List<String> documentKeys = document.topics().stream().map(CodeforcesTopicTags::canonicalKey).toList();
            boolean seen = found.stream().anyMatch(hit -> hit.documentId().equals(document.documentId()));
            boolean topicOk = documentKeys.stream().anyMatch(keys::contains);
            boolean levelOk = levels.isEmpty() || levels.contains(document.difficulty());
            if (!seen && topicOk && levelOk) {
                found.add(new KnowledgeHit(document.documentId(), KnowledgeType.RECURSO, document.title(),
                        document.source(), document.topics(), documentKeys, document.difficulty(), null, null, "", 0));
            }
        }
        return found.stream().limit(LIMIT).toList();
    }

    /** El nivel del problema y los vecinos hasta {@code levelWindow} niveles de distancia. */
    private List<DifficultyLevel> window(DifficultyLevel level) {
        List<DifficultyLevel> levels = new ArrayList<>();
        for (DifficultyLevel candidate : DifficultyLevel.values()) {
            if (Math.abs(candidate.ordinal() - level.ordinal()) <= properties.levelWindow()) {
                levels.add(candidate);
            }
        }
        return levels;
    }
}
