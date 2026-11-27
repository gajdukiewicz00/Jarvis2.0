package org.jarvis.memory.hcr;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;

class HcrRankingTest {
    private HcrApi.Candidate c(String id, double score) { return new HcrApi.Candidate(id, score); }
    @Test void usesRanksNotRawScoresAndDeduplicatesAcrossBranches() {
        var result = HcrRanking.fuse(List.of(c("a", .9), c("b", .8)), List.of(c("b", 900), c("c", -5)), 5);
        assertThat(result).extracting(HcrApi.Candidate::memoryId).containsExactly("b", "a", "c");
        assertThat(result.getFirst().score()).isCloseTo(1.0 / 61 + 1.0 / 62, within(1e-15));
        assertThat(result.get(1).score()).isEqualTo(1.0 / 61);
    }
    @Test void tiesUseAscendingIdAndTopK() {
        assertThat(HcrRanking.fuse(List.of(c("z", 1)), List.of(c("a", 1)), 1)).containsExactly(c("a", 1.0 / 61));
    }
    @Test void handlesEmptyComponents() {
        assertThat(HcrRanking.fuse(List.of(), List.of(), 5)).isEmpty();
        assertThat(HcrRanking.fuse(List.of(), List.of(c("a", .7)), 5)).containsExactly(c("a", 1.0 / 61));
        assertThat(HcrRanking.fuse(List.of(c("a", .7)), List.of(), 5)).containsExactly(c("a", 1.0 / 61));
    }
    @Test void onlyTenCandidatesPerBranchParticipate() {
        var branch = IntStream.range(0, 11).mapToObj(i -> c("m" + i, 1)).toList();
        var result = HcrRanking.fuse(branch, List.of(c("m10", 1)), 5);
        assertThat(result.getFirst()).isEqualTo(c("m0", 1.0 / 61));
        assertThat(result.get(1)).isEqualTo(c("m10", 1.0 / 61));
    }
    @Test void rejectsDuplicateIdsWithinBranchAndNonfiniteScores() {
        assertThatThrownBy(() -> HcrRanking.fuse(List.of(c("a", 1), c("a", 1)), List.of(), 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HcrRanking.fuse(List.of(c("a", Double.NaN)), List.of(), 5)).isInstanceOf(IllegalArgumentException.class);
        for (int limit : new int[]{0, 6}) {
            assertThatThrownBy(() -> HcrRanking.fuse(List.of(), List.of(), limit)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
