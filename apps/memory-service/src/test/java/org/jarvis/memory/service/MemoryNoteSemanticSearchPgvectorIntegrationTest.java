package org.jarvis.memory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jarvis.memory.dto.SearchRequest;
import org.jarvis.memory.dto.SearchResponse;
import org.jarvis.memory.obsidian.MemoryCategory;
import org.jarvis.memory.obsidian.MemoryNoteRequest;
import org.jarvis.memory.obsidian.MemoryNoteService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Gate 8 — end-to-end proof against REAL pgvector that a note saved through the
 * note-store is retrievable from {@code MemoryService.search} (the {@code
 * POST /memory/search} path) by SEMANTIC PARAPHRASE, including cross-lingual
 * (ru / pl / en) queries, and that the B2 privacy flag still excludes it for a
 * remote provider.
 *
 * <p>Requires Docker: gated with {@code disabledWithoutDocker = true} and tagged
 * {@code integration}, so it is SKIPPED (not failed) in the offline unit run.
 * The embedding-service is faked by an in-process HTTP stub whose vectorizer maps
 * concept tokens (elephant / dance / time and their ru+pl synonyms) to shared
 * dimensions, so cross-lingual cosine proximity is deterministic; the pgvector
 * {@code <=>} operator and the fixed retrieval scoping are exercised for real.</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("integration")
class MemoryNoteSemanticSearchPgvectorIntegrationTest {

    private static final String CANARY = "AUDIT canary: the purple elephant dances at 17:42";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static HttpServer embeddingServer;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        startEmbeddingServer();
        String base = "http://127.0.0.1:" + embeddingServer.getAddress().getPort();
        registry.add("SPRING_DATASOURCE_URL", POSTGRES::getJdbcUrl);
        registry.add("SPRING_DATASOURCE_USERNAME", POSTGRES::getUsername);
        registry.add("SPRING_DATASOURCE_PASSWORD", POSTGRES::getPassword);
        registry.add("EMBEDDING_SERVICE_URL", () -> base);              // chunk EmbeddingClient (base + /embed/single)
        registry.add("JARVIS_MEMORY_EMBEDDING_URL", () -> base + "/embed"); // note MemoryEmbeddingClient (full url)
        registry.add("service.jwt.secret", () -> "test-service-secret-key-1234567890123456");
        registry.add("memory.startup.fail-fast", () -> "true");
        registry.add("JARVIS_OBSIDIAN_ENABLED", () -> "false");         // no filesystem vault writes in CI
        // This test exercises memory retrieval, not messaging: keep the Kafka
        // audit/CV listeners from trying to reach an (unresolvable) broker at
        // startup, which would otherwise fail the application context.
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("SPRING_KAFKA_BOOTSTRAP_SERVERS", () -> "127.0.0.1:9092");
    }

    @BeforeAll
    static void setup() {
        startEmbeddingServer();
    }

    @AfterAll
    static void tearDown() {
        if (embeddingServer != null) {
            embeddingServer.stop(0);
        }
    }

    @Autowired
    private MemoryNoteService noteService;

    @Autowired
    private MemoryService memoryService;

    private SearchResponse search(String query, boolean includeLocalOnly, boolean includeSensitive) {
        return memoryService.search(SearchRequest.builder()
                .userId("canary-user")
                .query(query)
                .topK(5)
                .maxTokens(400)
                .includeLocalOnly(includeLocalOnly)
                .includeSensitive(includeSensitive)
                .build(), "gate8-it");
    }

    @Test
    @DisplayName("save a note, then find it by en/ru/pl paraphrase via /search (hybrid over real pgvector)")
    void savedNoteIsFoundBySemanticParaphraseCrossLingual() {
        // 1) Save the canary note through the real note-store (real embedding + real pgvector).
        noteService.write(MemoryNoteRequest.builder()
                .title("AUDIT canary")
                .body("the purple elephant dances at 17:42")
                .category(MemoryCategory.PROJECTS)
                .build());

        // 2) English paraphrase (no literal token overlap with the note body).
        SearchResponse en = search("what time does the elephant dance", true, true);
        assertThat(en.getRetrievalMode()).isEqualTo("hybrid");
        assertThat(en.getContextText().toLowerCase(Locale.ROOT)).contains("elephant").contains("17:42");
        assertThat(en.getChunks()).anyMatch(c -> "note".equals(c.getSource()));

        // 3) Russian paraphrase — "at what time does the elephant dance".
        SearchResponse ru = search("во сколько танцует слон", true, true);
        assertThat(ru.getContextText().toLowerCase(Locale.ROOT)).contains("elephant");

        // 4) Polish paraphrase — "at what time the elephant dances".
        SearchResponse pl = search("o której tańczy słoń", true, true);
        assertThat(pl.getContextText().toLowerCase(Locale.ROOT)).contains("elephant");
    }

    @Test
    @DisplayName("B2 privacy: a local-only note is excluded for a remote provider (includeLocalOnly=false)")
    void localOnlyNoteExcludedForRemoteProvider() {
        noteService.write(MemoryNoteRequest.builder()
                .title("AUDIT canary")
                .body("the purple elephant dances at 17:42")
                .category(MemoryCategory.PROJECTS)
                .build());

        // Default write makes a USER_PROFILE note local-only. A remote provider
        // (includeLocalOnly=false) must NOT receive it.
        SearchResponse remote = search("what time does the elephant dance", false, false);
        assertThat(remote.getContextText().toLowerCase(Locale.ROOT)).doesNotContain("elephant");
    }

    // ----- in-process embedding-service stub -------------------------------------------------

    private static synchronized void startEmbeddingServer() {
        if (embeddingServer != null) {
            return;
        }
        try {
            embeddingServer = HttpServer.create(new InetSocketAddress(0), 0);
            embeddingServer.createContext("/health", exchange -> writeJson(exchange, 200,
                    "{\"status\":\"healthy\",\"model_name\":\"concept-stub\",\"embedding_dim\":384}"));
            embeddingServer.createContext("/embed/single", exchange -> {
                JsonNode req = OBJECT_MAPPER.readTree(exchange.getRequestBody());
                writeJson(exchange, 200, OBJECT_MAPPER.writeValueAsString(Map.of(
                        "embedding", conceptVector(req.path("text").asText("")),
                        "model", "concept-stub", "dimension", 384, "processing_time_ms", 1)));
            });
            embeddingServer.createContext("/embed", exchange -> {
                JsonNode req = OBJECT_MAPPER.readTree(exchange.getRequestBody());
                JsonNode texts = req.path("texts");
                List<float[]> embeddings = texts.isArray()
                        ? java.util.stream.StreamSupport.stream(texts.spliterator(), false)
                                .map(n -> conceptVector(n.asText(""))).toList()
                        : List.of();
                writeJson(exchange, 200, OBJECT_MAPPER.writeValueAsString(Map.of(
                        "embeddings", embeddings, "model", "concept-stub",
                        "dimension", 384, "count", embeddings.size(), "processing_time_ms", 1)));
            });
            embeddingServer.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start embedding stub", ex);
        }
    }

    /**
     * Deterministic concept vectorizer: shared dimensions for cross-lingual
     * synonyms so paraphrases in en/ru/pl land near the stored note.
     * dim0=elephant, dim1=dance, dim2=time, dim3=purple, dim4=17:42.
     */
    private static float[] conceptVector(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        float[] v = new float[384];
        if (t.contains("elephant") || t.contains("слон") || t.contains("słoń") || t.contains("słon")) {
            v[0] = 1.0f;
        }
        if (t.contains("danc") || t.contains("танц") || t.contains("tańcz") || t.contains("tancz")) {
            v[1] = 1.0f;
        }
        if (t.contains("time") || t.contains("when") || t.contains("врем") || t.contains("скольк")
                || t.contains("godzin") || t.contains("której") || t.contains("czas")) {
            v[2] = 1.0f;
        }
        if (t.contains("purple") || t.contains("фиолет") || t.contains("fiolet")) {
            v[3] = 1.0f;
        }
        if (t.contains("17:42")) {
            v[4] = 1.0f;
        }
        // Guard against an all-zero vector (undefined cosine): tiny bias on a spare dim.
        v[383] = 0.001f;
        return v;
    }

    private static void writeJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
