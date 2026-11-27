package org.jarvis.memory.hcr;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Exact pgvector search with owner isolation and aggregation before candidate LIMIT. */
@Repository
public class HcrRepository {
    private final JdbcTemplate jdbc;
    public HcrRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public HcrApi.Memory get(String owner, String id) {
        return jdbc.query("SELECT memory_id, original_text, version FROM hcr_memory_record WHERE owner_id=? AND memory_id=?",
                (r, n) -> new HcrApi.Memory(r.getString(1), r.getString(2), r.getLong(3)), owner, id)
                .stream().findFirst().orElseThrow(HcrException::notFound);
    }
    @Transactional
    public HcrApi.Memory create(String owner, String id, String text, List<String> chunks, List<String> labels,
                                List<List<Float>> chunkVectors, List<List<Float>> labelVectors) {
        jdbc.update("INSERT INTO hcr_memory_record(owner_id,memory_id,original_text,version) VALUES (?,?,?,1)", owner, id, text);
        replace(owner, id, chunks, labels, chunkVectors, labelVectors);
        return new HcrApi.Memory(id, text, 1);
    }
    @Transactional
    public HcrApi.Memory update(String owner, String id, String text, long version, List<String> chunks, List<String> labels,
                                List<List<Float>> chunkVectors, List<List<Float>> labelVectors) {
        int changed = jdbc.update("UPDATE hcr_memory_record SET original_text=?,version=version+1 WHERE owner_id=? AND memory_id=? AND version=?",
                text, owner, id, version);
        if (changed == 0) { get(owner, id); throw HcrException.conflict(); }
        replace(owner, id, chunks, labels, chunkVectors, labelVectors);
        return new HcrApi.Memory(id, text, version + 1);
    }
    private void replace(String owner, String id, List<String> chunks, List<String> labels,
                          List<List<Float>> chunkVectors, List<List<Float>> labelVectors) {
        if (chunks.isEmpty() || chunks.size() != chunkVectors.size() || labels.size() != 3 || labelVectors.size() != 3) {
            throw HcrException.invalidModelOutput();
        }
        jdbc.update("DELETE FROM hcr_memory_representation WHERE owner_id=? AND memory_id=?", owner, id);
        insert(owner, id, "original", chunks, chunkVectors);
        insert(owner, id, "classification", labels, labelVectors);
    }
    private void insert(String owner, String id, String kind, List<String> texts, List<List<Float>> vectors) {
        for (int i = 0; i < texts.size(); i++) {
            jdbc.update("INSERT INTO hcr_memory_representation(owner_id,memory_id,kind,ordinal,description,embedding) VALUES (?,?,?,?,?,CAST(? AS vector))",
                    owner, id, kind, i, texts.get(i), HcrEmbeddings.literal(vectors.get(i)));
        }
    }
    public List<HcrApi.Candidate> search(String owner, List<List<Float>> queries, boolean classifiedMemory) {
        if (queries.size() != (classifiedMemory ? 3 : 1)) { throw new IllegalArgumentException("Wrong query vector count"); }
        String placeholders = String.join(",", Collections.nCopies(queries.size(), "(CAST(? AS vector))"));
        List<Object> args = new ArrayList<>();
        queries.forEach(v -> args.add(HcrEmbeddings.literal(v)));
        args.add(owner); args.add(classifiedMemory ? "classification" : "original");
        return jdbc.query("""
                WITH query_vectors(embedding) AS (VALUES %s), scores AS (
                    SELECT memory_id, MAX(1 - (r.embedding <=> q.embedding)) AS score
                    FROM hcr_memory_representation r CROSS JOIN query_vectors q
                    WHERE owner_id=? AND kind=? GROUP BY memory_id)
                SELECT memory_id,score FROM scores WHERE score >= 0.5
                ORDER BY score DESC,memory_id COLLATE "C" ASC LIMIT 10
                """.formatted(placeholders), (r, n) -> new HcrApi.Candidate(r.getString(1), r.getDouble(2)), args.toArray());
    }
}
