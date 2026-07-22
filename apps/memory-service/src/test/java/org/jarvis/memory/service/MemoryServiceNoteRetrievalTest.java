package org.jarvis.memory.service;

import org.jarvis.memory.dto.SearchRequest;
import org.jarvis.memory.dto.SearchResponse;
import org.jarvis.memory.obsidian.MemoryCategory;
import org.jarvis.memory.obsidian.MemoryNoteEntity;
import org.jarvis.memory.obsidian.MemoryNoteService;
import org.jarvis.memory.repository.ConversationMessageRepository;
import org.jarvis.memory.repository.MemoryChunkRepository;
import org.jarvis.memory.repository.SessionSummaryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Gate 8 — the retrieval-scoping fix at the {@link MemoryService#search} level:
 * a note saved through the note-store is now returned by the plain
 * {@code POST /memory/search} endpoint (previously it only ever queried
 * {@code memory_chunk}). Plain-mock style (no {@code MockitoExtension}) so the
 * chunk-store scaffolding stubs don't trip strict-stubbing.
 */
class MemoryServiceNoteRetrievalTest {

    private ConversationMessageRepository messageRepository;
    private MemoryChunkRepository chunkRepository;
    private SessionSummaryRepository summaryRepository;
    private EmbeddingClient embeddingClient;
    private ChunkingService chunkingService;
    private MemoryIngestService memoryIngestService;
    private MemoryNoteService noteService;
    private MemoryService memoryService;

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-21T12:00:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        messageRepository = mock(ConversationMessageRepository.class);
        chunkRepository = mock(MemoryChunkRepository.class);
        summaryRepository = mock(SessionSummaryRepository.class);
        embeddingClient = mock(EmbeddingClient.class);
        chunkingService = mock(ChunkingService.class);
        memoryIngestService = mock(MemoryIngestService.class);
        noteService = mock(MemoryNoteService.class);

        memoryService = new MemoryService(messageRepository, chunkRepository, summaryRepository,
                embeddingClient, chunkingService, memoryIngestService, clock);
        ReflectionTestUtils.setField(memoryService, "defaultTopK", 5);
        ReflectionTestUtils.setField(memoryService, "defaultMaxTokens", 600);
        ReflectionTestUtils.setField(memoryService, "defaultMinSimilarity", 0.5d);
        ReflectionTestUtils.setField(memoryService, "noteService", noteService);

        // Chunk-store is empty for this user (no conversation history) -> the note
        // is the only thing that can satisfy the query.
        when(embeddingClient.embed(anyString(), anyString())).thenReturn(List.of(0.1f, 0.2f, 0.3f));
        when(chunkRepository.findSimilarWithDistance(anyString(), any(float[].class), any(Double.class), any(Pageable.class)))
                .thenReturn(List.of());
        when(chunkRepository.countByUserId(anyString())).thenReturn(0L);
        when(chunkRepository.findByUserIdOrderByCreatedAtDesc(anyString())).thenReturn(List.of());
        when(summaryRepository.findByUserIdOrderByUpdatedAtDesc(anyString())).thenReturn(List.of());
        when(chunkingService.estimateTokens(anyString())).thenReturn(12);
    }

    private MemoryNoteEntity canaryNote() {
        return MemoryNoteEntity.builder()
                .memoryId("mem-canary")
                .category(MemoryCategory.PROJECTS.name())
                .title("AUDIT canary")
                .body("the purple elephant dances at 17:42")
                .privacy("local-only")
                .status("ACTIVE")
                .createdAt(Instant.parse("2026-07-21T09:00:00Z"))
                .build();
    }

    private SearchRequest request(String query, boolean includeLocalOnly, boolean includeSensitive) {
        return SearchRequest.builder()
                .userId("canary-user")
                .query(query)
                .topK(5)
                .maxTokens(600)
                .includeLocalOnly(includeLocalOnly)
                .includeSensitive(includeSensitive)
                .build();
    }

    @Test
    @DisplayName("a saved note is now returned by POST /search (the Gate 8 fix)")
    void savedNoteIsReturnedBySemanticSearch() {
        when(noteService.searchHybrid(anyString(), anyInt(), anyBoolean(), anyBoolean()))
                .thenReturn(new MemoryNoteService.NoteSearchResult(List.of(canaryNote()), "hybrid"));

        SearchResponse response = memoryService.search(
                request("what time does the elephant dance", true, true), "corr-note");

        assertThat(response.getChunks()).hasSize(1);
        SearchResponse.ChunkResult hit = response.getChunks().get(0);
        assertThat(hit.getText().toLowerCase()).contains("elephant").contains("17:42");
        assertThat(hit.getSource()).isEqualTo("note");
        assertThat(hit.getSourceId()).isEqualTo("mem-canary");
        assertThat(response.getRetrievalMode()).isEqualTo("hybrid");
        assertThat(response.getContextText().toLowerCase()).contains("purple elephant");
    }

    @Test
    @DisplayName("privacy flags from the request are threaded through to the note-store")
    void privacyFlagsArePassedThrough() {
        when(noteService.searchHybrid(anyString(), anyInt(), anyBoolean(), anyBoolean()))
                .thenReturn(new MemoryNoteService.NoteSearchResult(List.of(), "none"));

        memoryService.search(request("elephant", false, false), "corr-priv");

        ArgumentCaptor<Boolean> localOnly = ArgumentCaptor.forClass(Boolean.class);
        ArgumentCaptor<Boolean> sensitive = ArgumentCaptor.forClass(Boolean.class);
        org.mockito.Mockito.verify(noteService).searchHybrid(
                eq("elephant"), anyInt(), localOnly.capture(), sensitive.capture());
        assertThat(localOnly.getValue()).isFalse();
        assertThat(sensitive.getValue()).isFalse();
    }

    @Test
    @DisplayName("a note-store failure never degrades the chunk search (fails soft)")
    void noteStoreFailureDoesNotBreakSearch() {
        when(noteService.searchHybrid(anyString(), anyInt(), anyBoolean(), anyBoolean()))
                .thenThrow(new RuntimeException("note store down"));

        SearchResponse response = memoryService.search(request("elephant", true, true), "corr-fail");

        // No exception; chunk-only (empty here) response is returned.
        assertThat(response.getChunks()).isEmpty();
        assertThat(response.getRetrievalMode()).isEqualTo("lexical-fallback");
    }

    @Test
    @DisplayName("regression: with the note service unwired, /search stays chunk-only (the old bug)")
    void withoutNoteServiceSearchStaysChunkOnly() {
        ReflectionTestUtils.setField(memoryService, "noteService", null);

        SearchResponse response = memoryService.search(
                request("what time does the elephant dance", true, true), "corr-legacy");

        assertThat(response.getChunks()).isEmpty(); // note is invisible to the chunk-only path
        assertThat(response.getRetrievalMode()).isEqualTo("lexical-fallback");
    }
}
