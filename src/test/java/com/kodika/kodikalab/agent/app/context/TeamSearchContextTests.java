package com.kodika.kodikalab.agent.app.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TeamSearchContextTests {
    @Test
    void completesModifiesClearsPreferencesAndStartsNewSearch() {
        var context = new TeamSearchContext();
        context.update(1, "a", "martes", null, List.of("Python"), false);
        var completed = context.update(1, "a", null, "Div3", null, false);
        assertThat(completed.missing()).isEmpty();
        assertThat(completed.availability()).isEqualTo("martes");
        assertThat(completed.preferences()).containsExactly("Python");
        var changed = context.update(1, "a", "jueves", null, List.of(), false);
        assertThat(changed.level()).isEqualTo("Div3"); assertThat(changed.preferences()).isEmpty();
        assertThat(changed.availability()).isEqualTo("jueves");
        var reset = context.update(1, "a", null, null, null, true);
        assertThat(reset.missing()).hasSize(2); assertThat(reset.preferences()).isEmpty();
    }

    @Test
    void isolatesUsersAndConversations() {
        var context = new TeamSearchContext(); context.update(1, "a", "martes", "Div3", null, false);
        assertThat(context.find(2, "a")).isEmpty(); assertThat(context.find(1, "b")).isEmpty();
    }

    @Test
    void expiresWithoutExtendingLifetimeOnRoutingReads() {
        Clock clock = mock(Clock.class); Instant start = Instant.parse("2026-11-30T00:00:00Z");
        when(clock.instant()).thenReturn(start);
        var context = new TeamSearchContext(clock); context.update(1, "a", "martes", "Div3", null, false);
        when(clock.instant()).thenReturn(start.plusSeconds(899)); assertThat(context.find(1, "a")).isPresent();
        when(clock.instant()).thenReturn(start.plusSeconds(900)); assertThat(context.find(1, "a")).isEmpty();
    }

    @Test
    void evictsOldestContextWhenCapacityIsReached() {
        var context = new TeamSearchContext();
        for (int i = 0; i <= 1000; i++) context.update(1, "c" + i, "martes", null, null, false);
        assertThat(context.find(1, "c0")).isEmpty(); assertThat(context.find(1, "c1000")).isPresent();
    }

    @Test
    void rejectsOversizedInputWithoutOverwritingTheLastCriteria() {
        var context = new TeamSearchContext(); context.update(1, "a", "martes", "Div3", null, false);
        assertThatThrownBy(() -> context.update(1, "a", "x".repeat(151), null, null, false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(context.find(1, "a").orElseThrow().availability()).isEqualTo("martes");
    }
}
