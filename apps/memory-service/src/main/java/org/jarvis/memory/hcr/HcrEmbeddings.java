package org.jarvis.memory.hcr;

import org.jarvis.memory.service.EmbeddingClient;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.UUID;

/** Reuses Jarvis's query/passage transport; rejects invalid vectors before persistence. */
@Component
public class HcrEmbeddings {
    private final EmbeddingClient client;
    public HcrEmbeddings(EmbeddingClient client) { this.client = client; }
    public List<Float> query(String text) {
        List<Float> vector;
        try { vector = client.embed(text, UUID.randomUUID().toString()); }
        catch (RuntimeException e) { throw HcrException.unavailable("Embedding provider"); }
        literal(vector); return vector;
    }
    public List<List<Float>> passages(List<String> texts) {
        List<List<Float>> vectors;
        try { vectors = client.embedBatch(texts, UUID.randomUUID().toString()); }
        catch (RuntimeException e) { throw HcrException.unavailable("Embedding provider"); }
        if (vectors == null || vectors.size() != texts.size()) { throw HcrException.invalidModelOutput(); }
        vectors.forEach(HcrEmbeddings::literal); return vectors;
    }
    static String literal(List<Float> vector) {
        if (vector == null || vector.size() != 384) { throw HcrException.invalidModelOutput(); }
        double norm = 0;
        for (Float value : vector) {
            if (value == null || !Float.isFinite(value)) { throw HcrException.invalidModelOutput(); }
            norm += (double) value * value;
        }
        if (norm == 0) { throw HcrException.invalidModelOutput(); }
        return vector.toString();
    }
}
