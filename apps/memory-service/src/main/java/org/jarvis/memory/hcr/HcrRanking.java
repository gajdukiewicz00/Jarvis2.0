package org.jarvis.memory.hcr;

import java.util.*;

/** Equal-weight RRF, identical to scripts/hcr/ranking.py; scores are not normalized. */
public final class HcrRanking {
    public static final int CANDIDATES = 10;
    public static final int RRF_K = 60;
    private HcrRanking() { }
    public static List<HcrApi.Candidate> fuse(List<HcrApi.Candidate> semantic, List<HcrApi.Candidate> classification, int limit) {
        if (limit < 1 || limit > 5) { throw new IllegalArgumentException("top_k must be between 1 and 5"); }
        Map<String, Double> scores = new HashMap<>();
        for (var branch : List.of(semantic, classification)) {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < Math.min(CANDIDATES, branch.size()); i++) {
                var hit = branch.get(i);
                if (!seen.add(hit.memoryId()) || !Double.isFinite(hit.score())) {
                    throw new IllegalArgumentException("Unique IDs and finite scores required");
                }
                scores.merge(hit.memoryId(), 1.0 / (RRF_K + i + 1), Double::sum);
            }
        }
        return scores.entrySet().stream().map(e -> new HcrApi.Candidate(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingDouble(HcrApi.Candidate::score).reversed().thenComparing(HcrApi.Candidate::memoryId))
                .limit(limit).toList();
    }
}
