package com.kodika.kodikalab.teams.studygroup;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TeamSearchMatcherTests {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Lun, Mié de 18:00 a 20:00|Lunes y miércoles de 18:00 a 20:00",
            "Mar y jue de 19:00 a 21:00|jueves y martes de 19 a 21",
            "Sábados de 15:00 a 18:00|Sáb de 15:00-18:00",
            "lunes|Lun",
            "martes por la noche|Mar noche"
    })
    void recognizesEquivalentStoredFormats(String a, String b) {
        assertThat(TeamSearchMatcher.sameSchedule(a, b)).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Lun de 18:00 a 20:00|Lun de 19:00 a 21:00",
            "Mar noche|Mar de 19:00 a 21:00",
            "Lun|Lun y Mié",
            "no el lunes|lunes",
            "Lun 25:00 a 27:00|Lun 25:00 a 27:00"
    })
    void neverInfersCompatibilityOrIgnoresNegation(String a, String b) {
        assertThat(TeamSearchMatcher.sameSchedule(a, b)).isFalse();
    }

    @Test void levelIdentifiersAreNormalizedWithoutInventingEquivalences() {
        assertThat(TeamSearchMatcher.sameLevel("nivel intermedio", "INTERMEDIO")).isTrue();
        assertThat(TeamSearchMatcher.sameLevel("Div 3", "Div3")).isTrue();
        assertThat(TeamSearchMatcher.sameLevel("principiante", "Div3")).isFalse();
    }

    @Test void preferencesMatchPhrasesInsideDescriptionsWithoutPartialWordsOrNegation() {
        assertThat(TeamSearchMatcher.mentionsPreference("grafos", "Equipo A", "Entrenamiento de grafos y programación dinámica.")).isTrue();
        assertThat(TeamSearchMatcher.mentionsPreference("practicar grafos", null, "Entrenamiento de grafos y programación dinámica.")).isTrue();
        assertThat(TeamSearchMatcher.mentionsPreference("Python", null, "Usamos Python para practicar")).isTrue();
        assertThat(TeamSearchMatcher.mentionsPreference("Python", null, "No usamos Python")).isFalse();
        assertThat(TeamSearchMatcher.mentionsPreference("Java", null, "Usamos JavaScript")).isFalse();
        assertThat(TeamSearchMatcher.mentionsPreference("sin costo", null, "Clases sin costo")).isTrue();
    }

    @Test void abbreviationsCanBeUsedToCompleteCriteria() {
        assertThat(new TeamSearchCriteria("Lun, Mié", "intermedio", null).missing()).isEmpty();
    }
}
