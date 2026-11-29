package com.kodika.kodikalab.recommendations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUserInfo;
import com.kodika.kodikalab.users.User;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CodeforcesProfileSummaryServiceTests {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");

    private final PractitionerProfileService profiles = mock(PractitionerProfileService.class);
    private final CodeforcesClient codeforces = mock(CodeforcesClient.class);
    private final CodeforcesProblemCatalog catalog = mock(CodeforcesProblemCatalog.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };
    private final CodeforcesProfileSummaryService service =
            new CodeforcesProfileSummaryService(profiles, codeforces, catalog, clock);
    private final User user = mock(User.class);
    private final PractitionerProfile profile = new PractitionerProfile();

    @BeforeEach
    void linkedPractitioner() {
        when(user.getId()).thenReturn(5);
        profile.setCodeforcesHandle("secret_handle");
        profile.setCodeforcesRating(1200);
        when(profiles.requirePractitionerProfile(5)).thenReturn(profile);
        when(codeforces.requireUser("secret_handle")).thenReturn(new CodeforcesUserInfo("secret_handle", 1432));
        when(catalog.problems()).thenReturn(List.of(
                problem(1, "Graph one", 900, "graphs"), problem(2, "Graph two", 1300, "graphs"),
                problem(3, "Dp one", 1450, "dp"), problem(4, "Stuck dp", 1700, "dp"),
                problem(5, "Retried", 1100, "math")));
        history(submission(1, "OK", 900, 90), submission(1, "OK", 900, 89),
                submission(2, "OK", 1300, 2), submission(3, "OK", 1450, 3),
                submission(4, "WRONG_ANSWER", 1700, 1), submission(5, "WRONG_ANSWER", 1100, 5),
                submission(5, "OK", 1100, 4));
    }

    @Test
    void summarizesTheCurrentRatingSolvedProblemsTopicsAndWhatIsStillPending() {
        var summary = service.summary(user);

        assertThat(summary.facts()).anyMatch(fact -> fact.contains("Rating actual") && fact.contains("1432"));
        assertThat(summary.facts()).contains("Problemas resueltos: 4", "Envíos aceptados: 5 de 7 (71 %)",
                "Problemas con envío aceptado en los últimos 30 días: 3");
        assertThat(summary.facts()).anyMatch(fact -> fact.startsWith("Temas con más resueltos: Grafos 2"));
        assertThat(summary.facts()).anyMatch(fact -> fact.startsWith("Temas poco practicados")
                && fact.contains("Implementación 0") && !fact.contains("Grafos"));
        assertThat(summary.facts()).anyMatch(fact -> fact.startsWith("Intentados sin resolver")
                && fact.contains("Stuck dp (1700; Programación dinámica)") && !fact.contains("Retried"));
        assertThat(summary.solvedByDifficulty()).extracting(CodeforcesProfileSummaryService.Bucket::label,
                        CodeforcesProfileSummaryService.Bucket::solved)
                .containsExactly(tuple("Hasta 999", 1), tuple("1000 a 1199", 1), tuple("1200 a 1399", 1),
                        tuple("1400 a 1599", 1));
        assertThat(summary.notices()).isEmpty();
        assertThat(summary.toString() + summary.facts() + summary.notices()).doesNotContain("secret_handle");
    }

    @Test
    void withoutAHandleNothingIsAskedToCodeforces() {
        profile.setCodeforcesHandle(null);

        var summary = service.summary(user);

        assertThat(summary.facts()).isEmpty();
        assertThat(summary.notices()).singleElement().asString().contains("usuario de Codeforces");
        verifyNoInteractions(codeforces, catalog);
    }

    @Test
    void anUnknownHandleIsExplainedWithoutShowingIt() {
        when(codeforces.findHistory("secret_handle", 5000)).thenThrow(new NotFoundException("no"));

        var summary = service.summary(user);

        assertThat(summary.facts()).isEmpty();
        assertThat(summary.notices()).singleElement().asString().contains("no reconoce")
                .doesNotContain("secret_handle");
    }

    @Test
    void ifCodeforcesDoesNotAnswerNothingIsInvented() {
        when(codeforces.findHistory("secret_handle", 5000)).thenThrow(new CodeforcesUnavailableException());

        var summary = service.summary(user);

        assertThat(summary.facts()).isEmpty();
        assertThat(summary.notices()).singleElement().asString().contains("No se pudo consultar");
    }

    @Test
    void ifOnlyTheRatingFailsTheStoredOneIsUsedAndMarkedAsPossiblyOld() {
        when(codeforces.requireUser("secret_handle")).thenThrow(new CodeforcesUnavailableException());

        var summary = service.summary(user);

        assertThat(summary.facts()).anyMatch(fact -> fact.contains("guardado") && fact.contains("1200"));
        assertThat(summary.facts()).contains("Problemas resueltos: 4");
    }

    @Test
    void withoutTheProblemsetTopicsAreLeftOutAndReported() {
        when(catalog.problems()).thenThrow(new CodeforcesUnavailableException());

        var summary = service.summary(user);

        assertThat(summary.facts()).noneMatch(fact -> fact.startsWith("Temas"));
        assertThat(summary.facts()).anyMatch(fact -> fact.startsWith("Intentados sin resolver")
                && fact.contains("4A (1700)"));
        assertThat(summary.notices()).singleElement().asString().contains("temas");
    }

    @Test
    void aCutHistoryNeverClaimsToBeComplete() {
        when(codeforces.findHistory("secret_handle", 5000))
                .thenReturn(Collections.nCopies(5000, submission(1, "OK", 900, 1)));

        var summary = service.summary(user);

        assertThat(summary.notices()).anyMatch(notice -> notice.contains("5000 envíos más recientes"));
    }

    @Test
    void aCompleteSummaryIsReusedForFifteenMinutes() {
        service.summary(user);
        now.set(NOW.plus(Duration.ofMinutes(14)));
        service.summary(user);
        verify(codeforces, times(1)).findHistory("secret_handle", 5000);

        now.set(NOW.plus(Duration.ofMinutes(16)));
        service.summary(user);
        verify(codeforces, times(2)).findHistory("secret_handle", 5000);
    }

    @Test
    void anIncompleteSummaryIsNotReused() {
        when(catalog.problems()).thenThrow(new CodeforcesUnavailableException());

        service.summary(user);
        service.summary(user);

        verify(codeforces, times(2)).findHistory("secret_handle", 5000);
    }

    private void history(CodeforcesSubmission... submissions) {
        when(codeforces.findHistory("secret_handle", 5000)).thenReturn(List.of(submissions));
    }

    private static CodeforcesSubmission submission(int contest, String verdict, int rating, int daysAgo) {
        return new CodeforcesSubmission(NOW.minus(Duration.ofDays(daysAgo)).getEpochSecond(), contest, "A", rating,
                verdict);
    }

    private static CodeforcesProblem problem(int contest, String name, int rating, String tag) {
        return new CodeforcesProblem(contest, "A", name, rating, List.of(tag));
    }
}
