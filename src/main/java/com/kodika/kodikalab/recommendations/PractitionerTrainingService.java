package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.analytics.TopicProgressService;
import com.kodika.kodikalab.analytics.dto.TopicProgressResponse.TopicProgress;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.profiles.practitioner.PractitionerLevel;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.users.User;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Lo que la plataforma sabe del entrenamiento del practicante autenticado: perfil y temas por reforzar (US-10). Un
 * dato que falta queda vacío; nunca se completa con un valor supuesto. El permiso sobre cada equipo lo comprueba
 * {@link TopicProgressService}.
 */
@Service
public class PractitionerTrainingService {
    private static final Logger log = LoggerFactory.getLogger(PractitionerTrainingService.class);
    private static final int MAX_TEAMS = 3;
    private static final int MAX_TOPICS = 5;

    private final PractitionerProfileService profiles;
    private final StudyGroupService groups;
    private final TopicProgressService progress;

    /** {@code codeforcesHandle} solo sirve para consultar el historial: nunca va a un prompt ni a una respuesta. */
    public record Training(PractitionerLevel level, Integer rating, String goal, String codeforcesHandle,
                           List<String> topicsToReinforce) {
        @Override
        public String toString() {
            return "Training[level=" + level + ", rating=" + rating + "]";
        }
    }

    public PractitionerTrainingService(PractitionerProfileService profiles, StudyGroupService groups,
                                       TopicProgressService progress) {
        this.profiles = profiles;
        this.groups = groups;
        this.progress = progress;
    }

    /** @param openTeamId equipo abierto en la aplicación; si no es uno activo propio, se miran los demás */
    public Training training(User user, Integer openTeamId) {
        PractitionerProfile profile = profile(user.getId());
        List<String> topics = topicsToReinforce(openTeamId);
        if (profile == null) {
            return new Training(null, null, null, null, topics);
        }
        // 0 is the column default for someone without a verified rating.
        Integer rating = profile.getCodeforcesRating() == null || profile.getCodeforcesRating() <= 0 ? null
                : profile.getCodeforcesRating();
        return new Training(profile.getCompetitiveLevel(), rating, text(profile.getGoal()),
                text(profile.getCodeforcesHandle()), topics);
    }

    private PractitionerProfile profile(Integer userId) {
        try {
            return profiles.requirePractitionerProfile(userId);
        } catch (NotFoundException missing) {
            return null;
        }
    }

    private List<String> topicsToReinforce(Integer openTeamId) {
        List<Integer> active;
        try {
            active = groups.findMyTeams().stream()
                    .filter(team -> team.membership() != null
                            && team.membership().status() == MembershipStatus.ACTIVO)
                    .map(MyTeamResponse::groupId).toList();
        } catch (RuntimeException unavailable) {
            log.warn("Teams are not available: {}", unavailable.getClass().getName());
            return List.of();
        }
        List<Integer> wanted = active.contains(openTeamId) ? List.of(openTeamId)
                : active.stream().limit(MAX_TEAMS).toList();
        return wanted.stream().flatMap(this::weakTopics).distinct().limit(MAX_TOPICS).toList();
    }

    /** Topics are optional data: a team without enough information is skipped. */
    private Stream<String> weakTopics(Integer teamId) {
        try {
            return progress.getProgress(teamId).topics().stream().filter(TopicProgress::needsReinforcement)
                    .map(TopicProgress::topicName);
        } catch (RuntimeException unavailable) {
            log.warn("Topic progress is not available: {}", unavailable.getClass().getName());
            return Stream.empty();
        }
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
