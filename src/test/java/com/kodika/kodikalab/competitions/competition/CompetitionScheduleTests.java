package com.kodika.kodikalab.competitions.competition;

import com.kodika.kodikalab.competitions.competition.dto.CompetitionTimetable;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompetitionScheduleTests {
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-10-20T14:00:00-05:00");
    private static final OffsetDateTime END = START.plusHours(5);

    @ParameterizedTest
    @CsvSource({
            "PROGRAMADA, -1, PROGRAMADA",
            "PROGRAMADA, 0, EN_CURSO",
            "PROGRAMADA, 299, EN_CURSO",
            "PROGRAMADA, 300, FINALIZADA",
            "EN_CURSO, -60, EN_CURSO",
            "EN_CURSO, 299, EN_CURSO",
            "EN_CURSO, 300, FINALIZADA",
            "FINALIZADA, -60, FINALIZADA",
            "FINALIZADA, 100, FINALIZADA"
    })
    void theStatusFollowsTheScheduleAndNeverGoesBack(CompetitionStatus stored, int minutesFromStart,
                                                     CompetitionStatus expected) {
        assertThat(stored.following(START, END, START.plusMinutes(minutesFromStart))).isEqualTo(expected);
    }

    @Test
    void appliesOnlyTheChangeThatIsStillPendingForTheStoredStatus() {
        CompetitionRepository repository = mock(CompetitionRepository.class);
        OffsetDateTime now = END.plusMinutes(1);
        when(repository.findDueBySchedule(now.withOffsetSameInstant(ZoneOffset.UTC))).thenReturn(List.of(
                new CompetitionTimetable(1, CompetitionStatus.PROGRAMADA, START, END),
                new CompetitionTimetable(2, CompetitionStatus.EN_CURSO, START, END)));

        new CompetitionSchedule(repository, Clock.fixed(now.toInstant(), ZoneOffset.UTC)).apply();

        verify(repository).advanceStatus(1, CompetitionStatus.PROGRAMADA, CompetitionStatus.FINALIZADA);
        verify(repository).advanceStatus(2, CompetitionStatus.EN_CURSO, CompetitionStatus.FINALIZADA);
    }
}
