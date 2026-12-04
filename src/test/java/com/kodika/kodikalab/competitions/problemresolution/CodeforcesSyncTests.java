package com.kodika.kodikalab.competitions.problemresolution;

import com.kodika.kodikalab.competitions.competitionaccess.ContestKeyRequiredException;
import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.competitions.competition.Competition;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competitionaccess.CompetitionAccessService;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblem;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemRepository;
import com.kodika.kodikalab.competitions.problemresolution.dto.CodeforcesTarget;
import com.kodika.kodikalab.competitions.problemresolution.dto.ManualResolutionRequest;
import com.kodika.kodikalab.problems.problem.Problem;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.teams.groupmembership.GroupMembership;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroup;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CodeforcesSyncTests {
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-11-01T10:00:00Z");

    private final List<ProblemResolution> stored = new ArrayList<>();
    private ProblemResolutionRepository repository;
    private ProblemResolutionService service;
    private CompetitionAccessService access;
    private PractitionerProfile practitioner;
    private Competition competition;
    private Problem problem;

    @BeforeEach
    void setUp() {
        repository = mock(ProblemResolutionRepository.class);
        var assignments = mock(CompetitionProblemRepository.class);
        var memberships = mock(GroupMembershipService.class);
        var groups = mock(StudyGroupService.class);
        var resolver = mock(CurrentUserResolver.class);
        access = mock(CompetitionAccessService.class);
        service = new ProblemResolutionServiceImpl(repository, assignments, memberships, groups, resolver, access);
        var user = new User();
        user.setId(10);
        user.setRole(Role.PRACTICANTE);
        user.setStatus(UserStatus.ACTIVO);
        when(resolver.currentUser()).thenReturn(user);
        var group = new StudyGroup();
        group.setId(1);
        practitioner = new PractitionerProfile();
        practitioner.setUserId(10);
        practitioner.setCodeforcesHandle(" tester ");
        var membership = new GroupMembership();
        membership.setId(20);
        membership.setGroup(group);
        membership.setPractitioner(practitioner);
        membership.setStatus(MembershipStatus.ACTIVO);
        competition = new Competition();
        competition.setId(30);
        competition.setGroup(group);
        competition.setStatus(CompetitionStatus.EN_CURSO);
        competition.setStartsAt(START);
        problem = new Problem();
        problem.setId(40);
        problem.setSourcePlatform(SourcePlatform.CODEFORCES);
        problem.setSourceCode("2279E");
        var assignment = new CompetitionProblem();
        assignment.setId(50);
        assignment.setCompetition(competition);
        assignment.setProblem(problem);
        when(groups.findSummaryById(1)).thenReturn(Optional.of(new StudyGroupSummary(1, 99)));
        when(memberships.findForUpdate(1, 10)).thenReturn(Optional.of(membership));
        when(assignments.findById(50)).thenReturn(Optional.of(assignment));
        when(repository.findByMembershipIdAndCompetitionProblemId(20, 50)).thenReturn(stored);
        when(repository.save(any())).thenAnswer(invocation -> {
            ProblemResolution resolution = invocation.getArgument(0);
            if (!stored.contains(resolution)) {
                stored.add(resolution);
            }
            return resolution;
        });
    }

    private static CodeforcesSubmission submission(long id, long minutesAfterStart, String verdict, int passed) {
        return new CodeforcesSubmission(START.plusMinutes(minutesAfterStart).toEpochSecond(), 2279, "E", null, verdict,
                id, passed, "C++23 (GCC 14-64, msys2)", 46, 102_400L);
    }

    @Test
    void targetNamesTheHandleAndTheCodeforcesProblem() {
        assertThat(service.codeforcesTarget(1, 50)).isEqualTo(new CodeforcesTarget("tester", 2279, "E", START));
    }

    @Test
    void aMissingHandleAsksToCompleteTheProfile() {
        practitioner.setCodeforcesHandle("  ");
        assertThatThrownBy(() -> service.codeforcesTarget(1, 50))
                .isInstanceOf(ConflictException.class).hasMessageContaining("usuario de Codeforces");
    }

    @Test
    void problemsFromOtherPlatformsCannotBeVerified() {
        problem.setSourcePlatform(null);
        assertThatThrownBy(() -> service.codeforcesTarget(1, 50)).isInstanceOf(ConflictException.class);
    }

    @Test
    void aScheduledCompetitionCannotBeVerified() {
        competition.setStatus(CompetitionStatus.PROGRAMADA);
        assertThatThrownBy(() -> service.codeforcesTarget(1, 50)).isInstanceOf(ConflictException.class)
                .hasMessage("La competencia aún no ha comenzado: podrás verificar tus envíos desde su hora de inicio");
    }

    @Test
    void aFinishedCompetitionImportsOnlyTheSubmissionsMadeBetweenStartAndEnd() {
        competition.setStatus(CompetitionStatus.FINALIZADA);
        competition.setEndsAt(START.plusMinutes(300));

        assertThat(service.codeforcesTarget(1, 50).since()).isEqualTo(START);
        var result = service.saveCodeforcesSubmissions(1, 50, List.of(
                submission(1, -1, "OK", 65),
                submission(2, 120, "OK", 65),
                submission(3, 301, "OK", 65)));

        assertThat(result.found()).isEqualTo(1);
        assertThat(result.imported()).isEqualTo(1);
        assertThat(stored).extracting(ProblemResolution::getExternalSubmissionId).containsExactly(2L);
        assertThat(stored.get(0).getSubmittedAt()).isEqualTo(START.plusMinutes(120));
    }

    @Test
    void aLockedFinishedContestStillCannotBeVerified() {
        competition.setStatus(CompetitionStatus.FINALIZADA);
        competition.setEndsAt(START.plusMinutes(300));
        org.mockito.Mockito.doThrow(new ContestKeyRequiredException()).when(access).requireAccess(
                org.mockito.ArgumentMatchers.<Competition>any(), org.mockito.ArgumentMatchers.any());

        assertThatThrownBy(() -> service.saveCodeforcesSubmissions(1, 50, List.of(submission(1, 10, "OK", 65))))
                .isInstanceOf(ContestKeyRequiredException.class);
        assertThat(stored).isEmpty();
    }

    @Test
    void onlySubmissionsInsideTheContestWindowAreImported() {
        competition.setEndsAt(START.plusMinutes(300));

        var result = service.saveCodeforcesSubmissions(1, 50, List.of(
                submission(1, -1, "OK", 65),        // antes del inicio
                submission(2, 0, "WRONG_ANSWER", 3), // justo al inicio: cuenta
                submission(3, 300, "OK", 65),        // justo al fin: cuenta
                submission(4, 301, "OK", 65)));      // después del fin

        assertThat(result.found()).isEqualTo(2);
        assertThat(stored).extracting(ProblemResolution::getExternalSubmissionId).containsExactly(2L, 3L);
    }

    @Test
    void storesEverySubmissionOfThatProblemSinceTheStartWithItsRealResult() {
        var result = service.saveCodeforcesSubmissions(1, 50, List.of(
                submission(2, 20, "OK", 65),
                submission(1, 10, "WRONG_ANSWER", 24),
                submission(3, -5, "OK", 65),
                new CodeforcesSubmission(START.plusMinutes(1).toEpochSecond(), 2279, "D", null, "OK",
                        4L, 39, "Java 21", 10, 1024L)));

        assertThat(result.found()).isEqualTo(2);
        assertThat(result.imported()).isEqualTo(2);
        assertThat(stored).extracting(ProblemResolution::getExternalSubmissionId).containsExactly(1L, 2L);
        var wrong = stored.get(0);
        assertThat(wrong.getVerdict()).isEqualTo(Verdict.WRONG_ANSWER);
        assertThat(wrong.getExternalVerdict()).isEqualTo("WRONG_ANSWER");
        assertThat(wrong.getPassedTests()).isEqualTo(24);
        assertThat(wrong.getLanguage()).isEqualTo("C++23 (GCC 14-64, msys2)");
        assertThat(wrong.getExecutionTimeMs()).isEqualTo(46);
        assertThat(wrong.getMemoryUsedKb()).isEqualTo(100);
        assertThat(wrong.getSubmittedAt()).isEqualTo(START.plusMinutes(10));
        assertThat(wrong.getEvidenceUrl()).isEqualTo("https://codeforces.com/contest/2279/submission/1");
    }

    @Test
    void verifyingAgainDoesNotDuplicateAndFinishesPendingVerdicts() {
        service.saveCodeforcesSubmissions(1, 50, List.of(submission(1, 10, "TESTING", 3)));
        assertThat(stored.get(0).getVerdict()).isEqualTo(Verdict.PENDIENTE);

        var result = service.saveCodeforcesSubmissions(1, 50, List.of(submission(1, 10, "TIME_LIMIT_EXCEEDED", 10)));

        assertThat(stored).hasSize(1);
        assertThat(stored.get(0).getVerdict()).isEqualTo(Verdict.TLE);
        assertThat(stored.get(0).getPassedTests()).isEqualTo(10);
        assertThat(result.imported()).isZero();
        assertThat(result.updated()).isEqualTo(1);
        assertThat(result.pending()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"OK,ACCEPTED", "WRONG_ANSWER,WRONG_ANSWER", "TIME_LIMIT_EXCEEDED,TLE", "MEMORY_LIMIT_EXCEEDED,MLE",
            "RUNTIME_ERROR,ERROR", "COMPILATION_ERROR,ERROR", "TESTING,PENDIENTE", ",PENDIENTE"})
    void translatesCodeforcesVerdicts(String codeforces, Verdict expected) {
        assertThat(CodeforcesVerdicts.toVerdict(codeforces)).isEqualTo(expected);
    }

    @Test
    void codeforcesProblemsCannotBeDeclaredSolvedByHand() {
        assertThatThrownBy(() -> service.registerManualAccepted(1, 50, new ManualResolutionRequest("Java 21", null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("Codeforces");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void aLockedContestCannotBeVerified() {
        org.mockito.Mockito.doThrow(new ContestKeyRequiredException()).when(access).requireAccess(
                org.mockito.ArgumentMatchers.<Competition>any(), org.mockito.ArgumentMatchers.any());

        assertThatThrownBy(() -> service.codeforcesTarget(1, 50)).isInstanceOf(ContestKeyRequiredException.class);
        assertThatThrownBy(() -> service.saveCodeforcesSubmissions(1, 50, List.of(submission(1, 10, "OK", 65))))
                .isInstanceOf(ContestKeyRequiredException.class);
        assertThat(stored).isEmpty();
    }
}
