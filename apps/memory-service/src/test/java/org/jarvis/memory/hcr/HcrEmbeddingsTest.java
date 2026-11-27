package org.jarvis.memory.hcr;

import org.jarvis.memory.service.EmbeddingClient;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class HcrEmbeddingsTest {
    static List<Float> vector(float x, float y) {
        var v = new ArrayList<Float>(Collections.nCopies(384, 0f)); v.set(0, x); v.set(1, y); return v;
    }
    @Test void validatesShapeFinitenessAndNonzeroNorm() {
        assertThat(HcrEmbeddings.literal(vector(1, 0))).startsWith("[1.0, 0.0");
        for (var v : List.of(List.<Float>of(), List.of(1f), vector(0, 0), vector(Float.NaN, 0), vector(Float.POSITIVE_INFINITY, 0))) {
            assertThatThrownBy(() -> HcrEmbeddings.literal(v)).isInstanceOf(HcrException.class);
        }
        var nullCoordinate = vector(1, 0); nullCoordinate.set(5, null);
        assertThatThrownBy(() -> HcrEmbeddings.literal(nullCoordinate)).isInstanceOf(HcrException.class);
        assertThatThrownBy(() -> HcrEmbeddings.literal(null)).isInstanceOf(HcrException.class);
    }
    @Test void usesExistingQueryAndPassageTransportAndValidatesBatchCount() {
        var transport = mock(EmbeddingClient.class); var embeddings = new HcrEmbeddings(transport);
        when(transport.embed(eq("question"), anyString())).thenReturn(vector(1, 0));
        when(transport.embedBatch(eq(List.of("passage")), anyString())).thenReturn(List.of(vector(0, 1)));
        assertThat(embeddings.query("question")).isEqualTo(vector(1, 0));
        assertThat(embeddings.passages(List.of("passage"))).containsExactly(vector(0, 1));
        when(transport.embedBatch(anyList(), anyString())).thenReturn(List.of());
        assertThatThrownBy(() -> embeddings.passages(List.of("x"))).isInstanceOf(HcrException.class);
        when(transport.embedBatch(anyList(), anyString())).thenReturn(null);
        assertThatThrownBy(() -> embeddings.passages(List.of("x"))).isInstanceOf(HcrException.class);
    }
    @Test void mapsTransportFailuresWithoutLeakingTheirMessages() {
        var transport = mock(EmbeddingClient.class); var embeddings = new HcrEmbeddings(transport);
        when(transport.embed(anyString(), anyString())).thenThrow(new RuntimeException("secret upstream response"));
        when(transport.embedBatch(anyList(), anyString())).thenThrow(new RuntimeException("secret upstream response"));
        assertThatThrownBy(() -> embeddings.query("x")).hasMessage("Embedding provider is unavailable");
        assertThatThrownBy(() -> embeddings.passages(List.of("x"))).hasMessage("Embedding provider is unavailable");
    }
}
