package com.kodika.kodikalab.recommendations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TeamSolvedServiceTests {
    private final GroupMembershipService memberships = mock(GroupMembershipService.class);
    private final PractitionerProfileService profiles = mock(PractitionerProfileService.class);
    private final CodeforcesClient codeforces = mock(CodeforcesClient.class);
    private final AtomicLong now = new AtomicLong();
    private final TeamSolvedService service = new TeamSolvedService(memberships, profiles, codeforces, now::get);
    private final List<GroupMemberData> members = new ArrayList<>();

    @Test
    void aProblemIsExcludedWhenHalfOrMoreOfTheReviewedMembersSolvedIt() {
        member(1, "ana", solved(1, "A"), solved(2, "a"), rejected(3, "A"));
        member(2, "beto", solved(1, "A"));
        member(3, "caro", solved(1, "A"));
        member(4, "dani");

        var team = service.solved(7);

        assertThat(team.reviewed()).isEqualTo(4);
        assertThat(team.excludes("1A")).isTrue();
        assertThat(team.excludes("2A")).isFalse();
        assertThat(team.claim("2A")).contains("1 de 4").doesNotContain("ana");
        assertThat(team.excludes("3A")).isFalse();
        assertThat(team.claim("3A")).isEmpty();
        assertThat(team.notices()).isEmpty();
    }

    @Test
    void exactlyHalfIsEnoughToExclude() {
        member(1, "ana", solved(1, "A"));
        member(2, "beto");

        assertThat(service.solved(7).excludes("1A")).isTrue();
    }

    @Test
    void onlyActiveMembersCount() {
        member(1, "ana", solved(1, "A"));
        members.add(new GroupMemberData(9, 7, 9, "Former", MembershipStatus.RETIRADO));

        assertThat(service.solved(7).reviewed()).isEqualTo(1);
        verify(profiles, never()).requirePractitionerProfile(9);
    }

    @Test
    void membersThatCannotBeReviewedAreReportedWithoutNamingThem() {
        member(1, "ana", solved(1, "A"));
        member(2, null);
        member(3, "ghost");
        when(codeforces.findHistory("ghost", 5000)).thenThrow(new NotFoundException("no"));
        members.add(new GroupMemberData(4, 7, 4, "No profile", MembershipStatus.ACTIVO));
        when(profiles.requirePractitionerProfile(4)).thenThrow(new NotFoundException("no"));

        var team = service.solved(7);

        assertThat(team.reviewed()).isEqualTo(1);
        assertThat(team.notices()).singleElement().asString().contains("1 de 4").doesNotContain("ghost", "ana");
    }

    @Test
    void anUnknownHandleIsAskedOnlyOnceSoItCannotUseUpTheTimeOfOthers() {
        member(1, "ghost");
        when(codeforces.findHistory("ghost", 5000)).thenThrow(new NotFoundException("no"));

        service.solved(7);
        var second = service.solved(7);

        assertThat(second.reviewed()).isZero();
        verify(codeforces, times(1)).findHistory("ghost", 5000);
    }

    @Test
    void historiesAreCachedForAnHour() {
        member(1, "ana", solved(1, "A"));

        service.solved(7);
        now.addAndGet(Duration.ofMinutes(59).toNanos());
        service.solved(7);
        verify(codeforces, times(1)).findHistory("ana", 5000);

        now.addAndGet(Duration.ofMinutes(2).toNanos());
        service.solved(7);
        verify(codeforces, times(2)).findHistory("ana", 5000);
    }

    @Test
    void theTimeBudgetStopsNewQueriesAndTheNextRequestContinues() {
        member(1, "ana", solved(1, "A"));
        member(2, "beto", solved(1, "A"));
        when(codeforces.findHistory("ana", 5000)).thenAnswer(call -> {
            now.addAndGet(Duration.ofSeconds(25).toNanos());
            return List.of(solved(1, "A"));
        });

        var first = service.solved(7);

        assertThat(first.reviewed()).isEqualTo(1);
        assertThat(first.notices()).singleElement().asString().contains("1 de 2", "Vuelve a pedirlo");
        verify(codeforces, never()).findHistory("beto", 5000);

        assertThat(service.solved(7).reviewed()).isEqualTo(2);
        verify(codeforces, times(1)).findHistory("ana", 5000);
    }

    @Test
    void afterTwoFailuresInARowCodeforcesIsNotAskedAgain() {
        member(1, "ana");
        member(2, "beto");
        member(3, "caro");
        when(codeforces.findHistory(anyString(), org.mockito.ArgumentMatchers.eq(5000)))
                .thenThrow(new CodeforcesUnavailableException());

        var team = service.solved(7);

        assertThat(team.reviewed()).isZero();
        assertThat(team.notices()).singleElement().asString().contains("ningún integrante");
        verify(codeforces, never()).findHistory("caro", 5000);
    }

    @Test
    void anUnavailableMemberListNeverBreaksTheRecommendation() {
        when(memberships.findMembersByTeamId(7)).thenThrow(new IllegalStateException("down"));

        var team = service.solved(7);

        assertThat(team.excludes("1A")).isFalse();
        assertThat(team.notices()).singleElement().asString().contains("integrantes");
    }

    private void member(int userId, String handle, CodeforcesSubmission... history) {
        members.add(new GroupMemberData(userId, 7, userId, "Member " + userId, MembershipStatus.ACTIVO));
        when(memberships.findMembersByTeamId(7)).thenReturn(members);
        PractitionerProfile profile = new PractitionerProfile();
        profile.setCodeforcesHandle(handle);
        when(profiles.requirePractitionerProfile(userId)).thenReturn(profile);
        if (handle != null) {
            when(codeforces.findHistory(handle, 5000)).thenReturn(List.of(history));
        }
    }

    private static CodeforcesSubmission solved(int contest, String index) {
        return new CodeforcesSubmission(1, contest, index, 1200, "OK");
    }

    private static CodeforcesSubmission rejected(int contest, String index) {
        return new CodeforcesSubmission(1, contest, index, 1200, "WRONG_ANSWER");
    }
}
