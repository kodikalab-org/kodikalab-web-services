package com.kodika.kodikalab.recommendations;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CandidateSamplerTests {
    private final List<Integer> ordered = IntStream.range(0, 30).boxed().toList();

    @Test
    void takesOneElementFromEachSliceOfTheWholeList() {
        assertThat(CandidateSampler.first().spread(ordered, 3)).containsExactly(0, 10, 20);
        assertThat(new CandidateSampler(bound -> bound - 1).spread(ordered, 3)).containsExactly(9, 19, 29);
    }

    @Test
    void aShortListIsReturnedComplete() {
        assertThat(CandidateSampler.first().spread(List.of(1, 2), 5)).containsExactly(1, 2);
    }

    @Test
    void repeatedRequestsDoNotAlwaysGiveTheSameElements() {
        CandidateSampler sampler = new CandidateSampler();

        assertThat(IntStream.range(0, 50).mapToObj(i -> sampler.spread(ordered, 3)).distinct().count())
                .isGreaterThan(1);
    }
}
