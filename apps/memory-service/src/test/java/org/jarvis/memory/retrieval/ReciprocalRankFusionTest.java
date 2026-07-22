package org.jarvis.memory.retrieval;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for the hybrid-retrieval ranking primitive. Pure — no Spring, no
 * database, no embeddings, no Docker.
 */
class ReciprocalRankFusionTest {

    @Test
    @DisplayName("a key ranked in both lists floats above single-list keys")
    void keyPresentInBothListsRanksHighest() {
        // semantic pass ranked [A, B]; keyword pass ranked [B, C].
        List<String> fused = ReciprocalRankFusion.fuse(
                ReciprocalRankFusion.DEFAULT_K, List.of(List.of("A", "B"), List.of("B", "C")));

        // B is the only key in BOTH lists -> its fused score dominates.
        assertThat(fused).containsExactly("B", "A", "C");
    }

    @Test
    @DisplayName("fused score is the sum of 1/(k+rank) contributions")
    void scoresFollowTheRrfFormula() {
        int k = ReciprocalRankFusion.DEFAULT_K;
        LinkedHashMap<String, Double> scores = ReciprocalRankFusion.fuseWithScores(
                k, List.of(List.of("A", "B"), List.of("B", "C")));

        assertThat(scores.get("A")).isEqualTo(1.0d / (k + 1));                     // sem rank 1
        assertThat(scores.get("B")).isEqualTo(1.0d / (k + 2) + 1.0d / (k + 1));    // sem rank 2 + kw rank 1
        assertThat(scores.get("C")).isEqualTo(1.0d / (k + 2));                     // kw rank 2
        assertThat(scores.get("B")).isGreaterThan(scores.get("A"));
    }

    @Test
    @DisplayName("a single list is returned in its own order")
    void singleListPreservesOrder() {
        List<String> fused = ReciprocalRankFusion.fuse(
                ReciprocalRankFusion.DEFAULT_K, List.of(List.of("x", "y", "z")));
        assertThat(fused).containsExactly("x", "y", "z");
    }

    @Test
    @DisplayName("equal scores break ties by first-seen order (stable)")
    void equalScoresBreakTiesByFirstSeen() {
        // Two disjoint lists, both single-element at rank 1 -> equal scores.
        List<String> fused = ReciprocalRankFusion.fuse(
                ReciprocalRankFusion.DEFAULT_K, List.of(List.of("first"), List.of("second")));
        assertThat(fused).containsExactly("first", "second");
    }

    @Test
    @DisplayName("within-list duplicates are scored once at their best rank")
    void withinListDuplicatesDoNotInflateScore() {
        LinkedHashMap<String, Double> scores = ReciprocalRankFusion.fuseWithScores(
                ReciprocalRankFusion.DEFAULT_K, List.of(List.of("A", "A", "B")));
        int k = ReciprocalRankFusion.DEFAULT_K;
        assertThat(scores.get("A")).isEqualTo(1.0d / (k + 1)); // only the first occurrence counts
        assertThat(scores.get("B")).isEqualTo(1.0d / (k + 2)); // B is rank 2, not rank 3
    }

    @Test
    @DisplayName("nulls (list and key) are ignored")
    void ignoresNullListsAndKeys() {
        java.util.List<String> withNull = new java.util.ArrayList<>();
        withNull.add("A");
        withNull.add(null);
        withNull.add("B");
        java.util.List<List<String>> lists = new java.util.ArrayList<>();
        lists.add(withNull);
        lists.add(null);

        List<String> fused = ReciprocalRankFusion.fuse(ReciprocalRankFusion.DEFAULT_K, lists);
        assertThat(fused).containsExactly("A", "B");
    }

    @Test
    @DisplayName("empty input yields an empty ranking")
    void emptyInputYieldsEmpty() {
        assertThat(ReciprocalRankFusion.fuse(ReciprocalRankFusion.DEFAULT_K, List.of())).isEmpty();
        assertThat(ReciprocalRankFusion.fuse(ReciprocalRankFusion.DEFAULT_K, null)).isEmpty();
    }

    @Test
    @DisplayName("k must be positive")
    void kMustBePositive() {
        assertThatThrownBy(() -> ReciprocalRankFusion.fuse(0, List.of(List.of("A"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
