package com.kodika.kodikalab.recommendations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.analytics.TopicProgressService;
import com.kodika.kodikalab.analytics.dto.TopicProgressResponse;
import com.kodika.kodikalab.analytics.dto.TopicProgressResponse.TopicProgress;
import com.kodika.kodikalab.analytics.dto.TopicProgressResponse.TopicStatus;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.profiles.practitioner.PractitionerLevel;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.users.User;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PractitionerTrainingServiceTests {
    private final PractitionerProfileService profiles = mock(PractitionerProfileService.class);
    private final StudyGroupService groups = mock(StudyGroupService.class);
    private final TopicProgressService progress = mock(TopicProgressService.class);
    private final PractitionerTrainingService service = new PractitionerTrainingService(profiles, groups, progress);
    private final User user = mock(User.class);

    @BeforeEach
    void practitionerWithTwoActiveTeams() {
        when(user.getId()).thenReturn(5);
        var profile = new PractitionerProfile();
        profile.setCompetitiveLevel(PractitionerLevel.AVANZADO);
        profile.setCodeforcesRating(0);
        profile.setCodeforcesHandle("  handle ");
        profile.setGoal(" ");
        when(profiles.requirePractitionerProfile(5)).thenReturn(profile);
        var teams = List.of(team(7, MembershipStatus.ACTIVO), team(8, MembershipStatus.ACTIVO),
                team(9, MembershipStatus.RETIRADO));
        when(groups.findMyTeams()).thenReturn(teams);
    }

    @Test
    void joinsTheTopicsToReinforceOfTheActiveTeamsAndLeavesUnknownValuesEmpty() {
        var first = response(topic("Grafos", true), topic("Cadenas", false));
        var second = response(topic("Grafos", true), topic("DP", true));
        when(progress.getProgress(7)).thenReturn(first);
        when(progress.getProgress(8)).thenReturn(second);

        var training = service.training(user, null);

        assertThat(training.level()).isEqualTo(PractitionerLevel.AVANZADO);
        // 0 is the column default, not a real rating.
        assertThat(training.rating()).isNull();
        assertThat(training.goal()).isNull();
        assertThat(training.codeforcesHandle()).isEqualTo("handle");
        assertThat(training.topicsToReinforce()).containsExactly("Grafos", "DP");
        verify(progress, never()).getProgress(9);
    }

    @Test
    void theOpenTeamIsTheOnlyOneReadWhenItIsAnOwnActiveOne() {
        var second = response(topic("DP", true));
        when(progress.getProgress(8)).thenReturn(second);

        assertThat(service.training(user, 8).topicsToReinforce()).containsExactly("DP");
        verify(progress, never()).getProgress(7);
    }

    @Test
    void missingProfileOrProgressNeverFails() {
        when(profiles.requirePractitionerProfile(5)).thenThrow(new NotFoundException("sin perfil"));
        when(progress.getProgress(7)).thenThrow(new ForbiddenException("no"));
        when(progress.getProgress(8)).thenThrow(new IllegalStateException("database"));

        var training = service.training(user, 99);

        assertThat(training.level()).isNull();
        assertThat(training.topicsToReinforce()).isEmpty();
    }

    private static MyTeamResponse team(int id, MembershipStatus status) {
        return new MyTeamResponse(id, "Team " + id, null, null, null, null, null, null, null, null, null,
                new MyTeamResponse.Membership(id, status, null, null, null, null));
    }

    private static TopicProgressResponse response(TopicProgress... topics) {
        return new TopicProgressResponse(7, 1, 5, 1, 0, 0, "c", Arrays.asList(topics));
    }

    private static TopicProgress topic(String name, boolean reinforce) {
        return new TopicProgress(1, name, 2, 0, 2, 0, BigDecimal.ZERO, TopicStatus.SIN_ACTIVIDAD, reinforce);
    }
}
