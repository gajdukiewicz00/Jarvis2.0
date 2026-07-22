package org.jarvis.memory.obsidian;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Gate 8 — unit tests for {@link MemoryNoteService#searchHybrid}: reciprocal-rank
 * fusion of the semantic (pgvector) and keyword (ILIKE) passes, and the B2 privacy
 * filter now being enforceable on semantic hits (the SELECT projects {@code
 * privacy}). Runs WITHOUT Docker: the pgvector query is faked at the
 * {@link JdbcTemplate} boundary and the keyword pass at the repository boundary.
 */
@SuppressWarnings("unchecked")
class MemoryNoteServiceHybridSearchTest {

    private MemoryNoteRepository repository;
    private MemoryEmbeddingClient embeddingClient;
    private JdbcTemplate jdbcTemplate;
    private MemoryNoteService service;

    @BeforeEach
    void setUp() {
        repository = mock(MemoryNoteRepository.class);
        ObsidianVaultWriter vaultWriter = mock(ObsidianVaultWriter.class);
        ObsidianMarkdownRenderer renderer = mock(ObsidianMarkdownRenderer.class);
        embeddingClient = mock(MemoryEmbeddingClient.class);
        ObjectProvider<org.jarvis.common.eventbus.AuditPublisher> noopProvider = mock(ObjectProvider.class);
        when(noopProvider.getIfAvailable()).thenReturn(null);
        service = new MemoryNoteService(repository, vaultWriter, renderer, embeddingClient, noopProvider);
        jdbcTemplate = mock(JdbcTemplate.class);
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbcTemplate);
        when(embeddingClient.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f, 0.3f});
    }

    private Map<String, Object> semanticRow(String memoryId, String title, String privacy) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("memory_id", memoryId);
        row.put("title", title);
        row.put("category", MemoryCategory.PROJECTS.name());
        row.put("body", "body of " + memoryId);
        row.put("vault_relative_path", null);
        row.put("created_at", java.sql.Timestamp.from(Instant.parse("2026-05-01T10:00:00Z")));
        row.put("privacy", privacy);
        row.put("scope", MemoryScope.USER_PROFILE.name());
        row.put("status", "ACTIVE");
        return row;
    }

    private MemoryNoteEntity note(String memoryId, String privacy) {
        return MemoryNoteEntity.builder()
                .memoryId(memoryId)
                .category(MemoryCategory.PROJECTS.name())
                .title("kw " + memoryId)
                .body("body of " + memoryId)
                .privacy(privacy)
                .status("ACTIVE")
                .createdAt(Instant.parse("2026-05-01T10:00:00Z"))
                .build();
    }

    @Test
    @DisplayName("fuses semantic + keyword passes; a note in both ranks first; mode=hybrid")
    void fusesSemanticAndKeywordAndReportsHybridMode() {
        // semantic pass -> [A, B]; keyword pass -> [B, C]  (B appears in both)
        when(jdbcTemplate.queryForList(anyString(), any(Object.class), any(Object.class), any(Object.class)))
                .thenReturn(List.of(semanticRow("A", "Alpha", "public"), semanticRow("B", "Bravo", "public")));
        when(repository.searchByText(any(), any(Pageable.class)))
                .thenReturn(List.of(note("B", "public"), note("C", "public")));

        MemoryNoteService.NoteSearchResult result = service.searchHybrid("q", 5, true, true);

        assertThat(result.mode()).isEqualTo("hybrid");
        assertThat(result.notes()).extracting(MemoryNoteEntity::getMemoryId)
                .containsExactly("B", "A", "C"); // B fused from both lists -> top
    }

    @Test
    @DisplayName("B2 privacy filter now excludes a local-only SEMANTIC hit (privacy projected)")
    void privacyFilterExcludesLocalOnlySemanticHitWhenProviderRemote() {
        // A single semantic hit flagged local-only. Before the fix the SELECT did
        // not project `privacy`, so getPrivacy()==null slipped past the filter.
        when(jdbcTemplate.queryForList(anyString(), any(Object.class), any(Object.class), any(Object.class)))
                .thenReturn(List.of(semanticRow("L", "Local secret", "local-only")));
        when(repository.searchByText(any(), any(Pageable.class))).thenReturn(List.of());

        // Remote provider: includeLocalOnly=false -> local-only note must be dropped.
        MemoryNoteService.NoteSearchResult excluded = service.searchHybrid("q", 5, false, true);
        assertThat(excluded.notes()).isEmpty();

        // Local provider: includeLocalOnly=true -> same note is returned.
        MemoryNoteService.NoteSearchResult included = service.searchHybrid("q", 5, true, true);
        assertThat(included.notes()).extracting(MemoryNoteEntity::getMemoryId).containsExactly("L");
    }

    @Test
    @DisplayName("empty semantic pass falls to keyword-only; mode=keyword")
    void keywordOnlyWhenSemanticEmpty() {
        when(jdbcTemplate.queryForList(anyString(), any(Object.class), any(Object.class), any(Object.class)))
                .thenReturn(List.of());
        when(repository.searchByText(any(), any(Pageable.class))).thenReturn(List.of(note("X", "public")));

        MemoryNoteService.NoteSearchResult result = service.searchHybrid("q", 5, true, true);

        assertThat(result.mode()).isEqualTo("keyword");
        assertThat(result.notes()).extracting(MemoryNoteEntity::getMemoryId).containsExactly("X");
    }
}
