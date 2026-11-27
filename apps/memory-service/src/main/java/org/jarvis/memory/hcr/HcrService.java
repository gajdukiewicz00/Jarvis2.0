package org.jarvis.memory.hcr;

import org.jarvis.memory.service.ChunkingService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Orchestrates the same three algorithms as the frozen research protocol. */
@Service
public class HcrService {
    private final ClassificationClient classifications;
    private final HcrEmbeddings embeddings;
    private final HcrRepository repository;
    private final ChunkingService chunker;
    public HcrService(ClassificationClient classifications, HcrEmbeddings embeddings, HcrRepository repository, ChunkingService chunker) {
        this.classifications = classifications; this.embeddings = embeddings; this.repository = repository; this.chunker = chunker;
    }
    public HcrApi.Memory create(String owner, HcrApi.WriteRequest request) {
        var chunks = chunks(request.text());
        var labels = classifications.classify(request.text(), false);
        return repository.create(owner, request.memoryId(), request.text(), chunks, labels,
                embeddings.passages(chunks), embeddings.passages(labels));
    }
    public HcrApi.Memory update(String owner, String id, HcrApi.UpdateRequest request) {
        if (repository.get(owner, id).version() != request.version()) { throw HcrException.conflict(); }
        var chunks = chunks(request.text());
        var labels = classifications.classify(request.text(), false);
        return repository.update(owner, id, request.text(), request.version(), chunks, labels,
                embeddings.passages(chunks), embeddings.passages(labels));
    }
    public HcrApi.Memory get(String owner, String id) { return repository.get(owner, id); }
    // A single snapshot keeps both branches and original texts on the same committed revision.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HcrApi.SearchResponse search(String owner, HcrApi.SearchRequest request) {
        List<HcrApi.Candidate> semantic = List.of();
        List<HcrApi.Candidate> classified = List.of();
        if (request.mode() != HcrApi.Mode.classification) {
            semantic = repository.search(owner, List.of(embeddings.query(request.query())), false);
        }
        if (request.mode() != HcrApi.Mode.semantic) {
            var vectors = classifications.classify(request.query(), true).stream().map(embeddings::query).toList();
            classified = repository.search(owner, vectors, true);
        }
        var candidates = switch (request.mode()) {
            case semantic -> semantic.stream().limit(request.limit()).toList();
            case classification -> classified.stream().limit(request.limit()).toList();
            case hybrid -> HcrRanking.fuse(semantic, classified, request.limit());
        };
        List<HcrApi.Hit> hits = new ArrayList<>();
        for (var candidate : candidates) {
            var memory = repository.get(owner, candidate.memoryId());
            hits.add(new HcrApi.Hit(memory.memoryId(), memory.text(), hits.size() + 1, candidate.score()));
        }
        return new HcrApi.SearchResponse(request.mode(), request.limit(), hits);
    }
    private List<String> chunks(String text) {
        String source = "user: " + text;
        var chunks = chunker.chunkConversation(List.of(source));
        return chunks.isEmpty() ? List.of(source.trim()) : chunks;
    }
}
