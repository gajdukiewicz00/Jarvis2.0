package org.jarvis.memory.retrieval;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gate 8 — Reciprocal Rank Fusion (RRF), after Cormack, Clarke &amp; Buettcher
 * (SIGIR 2009, "Reciprocal Rank Fusion outperforms Condorcet and individual
 * Rank Learning Methods").
 *
 * <p>Merges several independently-ranked candidate lists into a single ranking
 * <em>without</em> requiring the per-list scores to be comparable. This is
 * exactly the property hybrid retrieval needs: a vector cosine similarity and a
 * keyword/full-text match count live on different scales and cannot be added
 * directly, but their <em>ranks</em> can. Each list contributes
 * {@code 1 / (k + rank)} to every key it contains (rank is 1-based), and a key's
 * fused score is the sum of those contributions across all lists. A key that
 * ranks well in more than one list therefore floats to the top — which is what
 * lifts cross-lingual / paraphrase hits (found by the vector pass) and exact-token
 * hits (found by the keyword pass) above single-signal noise.</p>
 *
 * <p>{@code k} damps the influence of very high ranks; the canonical default is
 * {@code 60}. The utility is pure and deterministic (stable tie-break by
 * first-seen order), so it is fully unit-testable without a database, embeddings
 * or Docker.</p>
 */
public final class ReciprocalRankFusion {

    /** Canonical RRF damping constant from the original paper. */
    public static final int DEFAULT_K = 60;

    private ReciprocalRankFusion() {
    }

    /**
     * Fuse the given ranked lists and return the keys ordered by descending RRF
     * score (best first). Convenience wrapper over {@link #fuseWithScores}.
     */
    public static <K> List<K> fuse(int k, List<? extends List<K>> rankedLists) {
        return new ArrayList<>(fuseWithScores(k, rankedLists).keySet());
    }

    /**
     * Fuse the given ranked lists and return an ordered {@code key -> fused score}
     * map (iteration order = descending score, stable tie-break by the order a
     * key was first encountered).
     *
     * <p>Nulls are ignored (null lists, null keys). A key repeated within a single
     * list is scored only at its first (best) position, so a duplicate cannot
     * inflate a key's fused score.</p>
     *
     * @param k           damping constant, must be &gt; 0 (see {@link #DEFAULT_K})
     * @param rankedLists the per-signal ranked candidate lists, best-first
     */
    public static <K> LinkedHashMap<K, Double> fuseWithScores(int k, List<? extends List<K>> rankedLists) {
        if (k <= 0) {
            throw new IllegalArgumentException("RRF k must be > 0, was " + k);
        }
        Map<K, Double> scores = new LinkedHashMap<>();
        Map<K, Integer> firstSeen = new LinkedHashMap<>();
        int order = 0;

        if (rankedLists != null) {
            for (List<K> list : rankedLists) {
                if (list == null) {
                    continue;
                }
                Set<K> seenInThisList = new HashSet<>();
                int rank = 0;
                for (K key : list) {
                    if (key == null || !seenInThisList.add(key)) {
                        continue; // ignore nulls and within-list duplicates
                    }
                    rank++;
                    scores.merge(key, 1.0d / (k + rank), Double::sum);
                    if (!firstSeen.containsKey(key)) {
                        firstSeen.put(key, order++);
                    }
                }
            }
        }

        List<Map.Entry<K, Double>> entries = new ArrayList<>(scores.entrySet());
        entries.sort((a, b) -> {
            int byScore = Double.compare(b.getValue(), a.getValue());
            if (byScore != 0) {
                return byScore;
            }
            return Integer.compare(firstSeen.get(a.getKey()), firstSeen.get(b.getKey()));
        });

        LinkedHashMap<K, Double> ordered = new LinkedHashMap<>();
        for (Map.Entry<K, Double> entry : entries) {
            ordered.put(entry.getKey(), entry.getValue());
        }
        return ordered;
    }
}
