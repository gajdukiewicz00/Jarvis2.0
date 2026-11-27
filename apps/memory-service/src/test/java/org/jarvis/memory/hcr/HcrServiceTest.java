package org.jarvis.memory.hcr;

import org.jarvis.memory.service.ChunkingService;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class HcrServiceTest {
    final ClassificationClient classifier = mock(ClassificationClient.class);
    final HcrEmbeddings embeddings = mock(HcrEmbeddings.class);
    final HcrRepository repository = mock(HcrRepository.class);
    final HcrService service = new HcrService(classifier, embeddings, repository, new ChunkingService(500, 50, 100));
    @Test void semanticDoesNotInvokeClassifierAndReturnsOriginalText() {
        var v = HcrEmbeddingsTest.vector(1, 0);
        when(embeddings.query("q")).thenReturn(v);
        when(repository.search("owner", List.of(v), false)).thenReturn(List.of(new HcrApi.Candidate("a", .8), new HcrApi.Candidate("b", .7)));
        when(repository.get("owner", "a")).thenReturn(new HcrApi.Memory("a", "original", 1));
        var result = service.search("owner", new HcrApi.SearchRequest("q", HcrApi.Mode.semantic, 1));
        assertThat(result.results()).containsExactly(new HcrApi.Hit("a", "original", 1, .8));
        verifyNoInteractions(classifier); verify(repository, never()).get("owner", "b");
    }
    @Test void classificationUsesThreeQueryRepresentationsAndNoOriginalQueryVector() {
        when(classifier.classify("q", true)).thenReturn(List.of("one", "two", "three"));
        when(embeddings.query(anyString())).thenReturn(HcrEmbeddingsTest.vector(1, 0));
        when(repository.search(eq("owner"), anyList(), eq(true))).thenReturn(List.of());
        assertThat(service.search("owner", new HcrApi.SearchRequest("q", HcrApi.Mode.classification, null)).results()).isEmpty();
        verify(embeddings, never()).query("q"); verify(embeddings, times(3)).query(anyString());
    }
    @Test void hybridPropagatesComponentFailureWithoutFallback() {
        when(embeddings.query("q")).thenReturn(HcrEmbeddingsTest.vector(1, 0));
        when(repository.search(anyString(), anyList(), eq(false))).thenReturn(List.of());
        when(classifier.classify("q", true)).thenThrow(HcrException.unavailable("Classification provider"));
        assertThatThrownBy(() -> service.search("o", new HcrApi.SearchRequest("q", HcrApi.Mode.hybrid, 5))).isInstanceOf(HcrException.class);
    }
    @Test void createPersistsShortTextFallbackAndThreeClassifications() {
        when(classifier.classify("fact", false)).thenReturn(List.of("one", "two", "three"));
        when(embeddings.passages(anyList())).thenReturn(List.of(HcrEmbeddingsTest.vector(1, 0)));
        service.create("owner", new HcrApi.WriteRequest("id", "fact"));
        verify(embeddings).passages(List.of("user: fact"));
        verify(embeddings).passages(List.of("one", "two", "three"));
        verify(repository).create(eq("owner"), eq("id"), eq("fact"), eq(List.of("user: fact")), eq(List.of("one", "two", "three")), anyList(), anyList());
    }
    @Test void updateRejectsStaleVersionBeforeModelCalls() {
        when(repository.get("o", "id")).thenReturn(new HcrApi.Memory("id", "old", 2));
        assertThatThrownBy(() -> service.update("o", "id", new HcrApi.UpdateRequest("new", 1L))).isInstanceOfSatisfying(HcrException.class, e -> assertThat(e.status()).isEqualTo(409));
        verifyNoInteractions(classifier, embeddings);
    }
}
