package com.kodika.kodikalab.agent.app.tools;

import com.kodika.kodikalab.agent.app.dto.ProblemInfo;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.agent.app.tools.ToolOutcome.Status;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService.Criteria;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService.Goal;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService.Result;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService.Suggestion;
import com.kodika.kodikalab.recommendations.ProblemRecommendation;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Tool del agente {@code practice}. Sigue las mismas reglas que {@link InsightTools}. */
@Component
public class PracticeTools {
    private final CurrentUserResolver currentUserResolver;
    private final PracticeRecommendationService recommendationService;

    public PracticeTools(CurrentUserResolver currentUserResolver, PracticeRecommendationService recommendationService) {
        this.currentUserResolver = currentUserResolver;
        this.recommendationService = recommendationService;
    }

    @Tool(name = "recommendPractice", description = "Recommends Codeforces problems for the practitioner who is "
            + "asking, to practice or to prepare for a contest. It returns candidates to choose from with "
            + "selectProblems. The application shows the problems and why each one was chosen, so do not list or "
            + "invent them.")
    public ToolOutcome recommendPractice(
            @ToolParam(required = false, description = "PRACTICE to train (default), or CONTEST when the user is "
                    + "preparing for a competition.") String goal,
            @ToolParam(required = false, description = "Topic the user asked for. Omit it to use the topics to "
                    + "reinforce.") String topic,
            @ToolParam(required = false, description = "Lowest difficulty rating, only if the user asked for "
                    + "one.") Integer minDifficulty,
            @ToolParam(required = false, description = "Highest difficulty rating, only if the user asked for "
                    + "one.") Integer maxDifficulty,
            ToolContext context) {
        User user = currentUserResolver.currentUser();
        if (!isActivePractitioner(user)) {
            return ToolOutcome.of(Status.DENIED, "Solo un practicante activo puede pedir práctica personal");
        }
        Goal wanted = goal != null && Goal.CONTEST.name().equalsIgnoreCase(goal.strip()) ? Goal.CONTEST
                : Goal.PRACTICE;
        Integer openTeam = context.getContext().get(ResponseData.TEAM_ID_KEY) instanceof Integer team ? team : null;
        Result result;
        try {
            result = recommendationService.recommend(user, new Criteria(wanted, topic, minDifficulty, maxDifficulty),
                    openTeam);
        } catch (ForbiddenException | NotFoundException | BadRequestException exception) {
            return ToolOutcome.of(Status.DENIED, exception.getMessage());
        }
        if (result.suggestions().isEmpty()) {
            return new ToolOutcome(Status.INSUFFICIENT_DATA, "No hay problemas que proponer con sustento",
                    result.notices());
        }
        List<String> details = new ArrayList<>(CandidateSelection.offer(ResponseData.from(context),
                result.suggestions().stream().map(PracticeTools::card).toList(),
                result.candidates().stream().map(PracticeTools::card).toList()));
        details.addAll(result.notices());
        return new ToolOutcome(Status.OK, "Candidatos listos en el detalle (clave | tema | dificultad | título | "
                + "fuente" + (wanted == Goal.CONTEST ? " | etapa" : "") + "): elige entre ellos", details);
    }

    @Tool(name = "selectProblems", description = "Chooses which of the candidates returned by recommendPractice "
            + "the practitioner sees. Call it once, after recommendPractice, using only the candidate keys it "
            + "returned. In a contest plan, choose at most 2 per stage.")
    public ToolOutcome selectProblems(
            @ToolParam(description = "The chosen candidates, each with its key.") List<ProblemSelection> selections,
            ToolContext context) {
        if (!isActivePractitioner(currentUserResolver.currentUser())) {
            return ToolOutcome.of(Status.DENIED, "Solo un practicante activo puede elegir su práctica");
        }
        return CandidateSelection.select(ResponseData.from(context), selections);
    }

    private static boolean isActivePractitioner(User user) {
        return user.getStatus() == UserStatus.ACTIVO && user.getRole() == Role.PRACTICANTE;
    }

    private static ProblemInfo card(Suggestion suggestion) {
        ProblemRecommendation problem = suggestion.problem();
        return new ProblemInfo(problem.problemId(), problem.title(), problem.url(), problem.topic(),
                problem.difficulty(), problem.reason(), problem.source().name(), suggestion.stage());
    }
}
