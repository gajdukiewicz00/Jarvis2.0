package org.jarvis.memory.hcr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.jarvis.common.security.ServiceJwtProvider;
import org.jarvis.memory.MemoryServiceApplication;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

/** Real HTTP + Spring security + JDBC + Flyway + PostgreSQL/pgvector.
 * Only model providers are deterministic HTTP fixtures (not a live-LLM quality evaluation).
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = MemoryServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.kafka.listener.auto-startup=false", "spring.kafka.admin.auto-create=false",
                "jarvis.memory.cv.enabled=false", "jarvis.memory.obsidian.enabled=false", "jarvis.memory.expiry.enabled=false"})
class HcrApiIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
    static final ObjectMapper JSON = new ObjectMapper();
    static final Map<String, List<Float>> VECTORS = new ConcurrentHashMap<>();
    static final Map<String, List<String>> LABELS = new ConcurrentHashMap<>();
    static final AtomicInteger GENERATIONS = new AtomicInteger();
    static volatile int modelStatus = 200;
    static volatile boolean invalidLabels;
    static volatile boolean invalidVector;
    static HttpServer provider;
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired HcrRepository repository;
    @Autowired ServiceJwtProvider jwt;

    @DynamicPropertySource static void config(DynamicPropertyRegistry r) throws IOException {
        startProvider();
        r.add("SPRING_DATASOURCE_URL", POSTGRES::getJdbcUrl);
        r.add("SPRING_DATASOURCE_USERNAME", POSTGRES::getUsername);
        r.add("SPRING_DATASOURCE_PASSWORD", POSTGRES::getPassword);
        r.add("EMBEDDING_SERVICE_URL", () -> "http://127.0.0.1:" + provider.getAddress().getPort());
        r.add("memory.hcr.llm-url", () -> "http://127.0.0.1:" + provider.getAddress().getPort());
        r.add("memory.hcr.model", () -> "fixture-model");
        r.add("service.jwt.secret", () -> "stage3-test-only-secret-at-least-32-bytes");
    }
    @BeforeEach void reset() {
        jdbc.update("DELETE FROM hcr_memory_representation"); jdbc.update("DELETE FROM hcr_memory_record");
        VECTORS.clear(); LABELS.clear(); GENERATIONS.set(0); modelStatus = 200; invalidLabels = false; invalidVector = false;
    }
    @AfterAll static void stop() { provider.stop(0); }
    static synchronized void startProvider() throws IOException {
        if (provider != null) { return; }
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/", e -> {
            Object body;
            int status = 200;
            String path = e.getRequestURI().getPath();
            if (path.equals("/health")) {
                body = Map.of("status", "healthy", "model_name", "fixture-embedder", "embedding_dim", 384);
            } else {
                var request = JSON.readTree(e.getRequestBody());
                if (path.equals("/v1/chat/completions")) {
                    GENERATIONS.incrementAndGet(); status = modelStatus;
                    String text = request.path("messages").get(1).path("content").asText().replace(" /no_think", "");
                    var labels = LABELS.getOrDefault(text, List.of(text + " topic", text + " intent", text + " action"));
                    body = Map.of("model", "fixture-model", "choices", List.of(Map.of("message", Map.of("content",
                            invalidLabels ? "not json" : JSON.writeValueAsString(Map.of("classifications", labels))))));
                } else if (path.equals("/embed/single")) {
                    if (!request.path("input_type").asText().equals("query")) { status = 400; }
                    body = Map.of("embedding", vector(request.path("text").asText()));
                } else {
                    if (!request.path("input_type").asText().equals("passage")) { status = 400; }
                    List<List<Float>> vectors = new ArrayList<>(); request.path("texts").forEach(t -> vectors.add(vector(t.asText())));
                    body = Map.of("embeddings", vectors);
                }
            }
            byte[] bytes = JSON.writeValueAsBytes(body);
            e.getResponseHeaders().set("Content-Type", "application/json"); e.sendResponseHeaders(status, bytes.length);
            try (var output = e.getResponseBody()) { output.write(bytes); }
        }); provider.start();
    }
    static List<Float> vector(String text) {
        if (invalidVector) { return List.of(0f); }
        return VECTORS.getOrDefault(text, text.contains("key") ? HcrEmbeddingsTest.vector(1, 0) : HcrEmbeddingsTest.vector(0, 1));
    }
    ResponseEntity<JsonNode> call(HttpMethod method, String path, String owner, Object body) {
        HttpHeaders headers = new HttpHeaders(); headers.setContentType(MediaType.APPLICATION_JSON);
        if (owner != null) {
            headers.set("X-Service-Token", jwt.createToken("stage3-test", List.of("SVC_INTERNAL")));
            headers.set("X-User-Id", owner);
        }
        return http.exchange("/api/v1/memory/hcr" + path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }
    void create(String id, String text) { assertThat(call(HttpMethod.POST, "/memories", "alice", Map.of("memory_id", id, "text", text)).getStatusCode().value()).isEqualTo(201); }
    ResponseEntity<JsonNode> search(String owner, HcrApi.Mode mode, String query, int k) {
        return call(HttpMethod.POST, "/search", owner, Map.of("query", query, "mode", mode.name(), "top_k", k));
    }
    @ParameterizedTest @EnumSource(HcrApi.Mode.class)
    void searchesViaRealHttpAndPgvectorAndPreservesOriginals(HcrApi.Mode mode) {
        create("b", "key in the green box"); create("a", "key in the blue box"); create("irrelevant", "choir rehearsal");
        int before = GENERATIONS.get(); var response = search("alice", mode, "where is the key", 2);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var hits = response.getBody().path("results");
        assertThat(hits.size()).isEqualTo(2); assertThat(hits.get(0).path("memory_id").asText()).isEqualTo("a");
        assertThat(hits.get(0).path("text").asText()).isEqualTo("key in the blue box");
        assertThat(hits.get(1).path("memory_id").asText()).isEqualTo("b");
        assertThat(hits.get(0).path("score").asDouble()).isCloseTo(mode == HcrApi.Mode.hybrid ? 2.0 / 61 : 1.0, within(1e-8));
        assertThat(GENERATIONS.get() - before).isEqualTo(mode == HcrApi.Mode.semantic ? 0 : 1);
    }
    @ParameterizedTest @EnumSource(HcrApi.Mode.class)
    void emptyResultsAndOwnershipIsolation(HcrApi.Mode mode) {
        assertThat(search("alice", mode, "key", 5).getBody().path("results")).isEmpty();
        create("same", "key");
        assertThat(search("bob", mode, "key", 5).getBody().path("results")).isEmpty();
        assertThat(call(HttpMethod.GET, "/memories/same", "bob", null).getStatusCode().value()).isEqualTo(404);
        assertThat(call(HttpMethod.PUT, "/memories/same", "bob", Map.of("text", "change", "version", 1)).getStatusCode().value()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/memories", "bob", Map.of("memory_id", "same", "text", "choir")).getStatusCode().value()).isEqualTo(201);
    }
    @Test void updatesReplaceRepresentationsAndRejectStaleWriters() {
        create("a", "key");
        assertThat(call(HttpMethod.PUT, "/memories/a", "alice", Map.of("text", "choir", "version", 1)).getBody().path("version").asLong()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM hcr_memory_representation WHERE kind='classification'", Integer.class)).isEqualTo(3);
        for (var mode : HcrApi.Mode.values()) { assertThat(search("alice", mode, "key", 5).getBody().path("results")).isEmpty(); }
        assertThat(call(HttpMethod.PUT, "/memories/a", "alice", Map.of("text", "key", "version", 1)).getStatusCode().value()).isEqualTo(409);
        assertThat(call(HttpMethod.POST, "/memories", "alice", Map.of("memory_id", "a", "text", "key")).getStatusCode().value()).isEqualTo(409);
        assertThat(call(HttpMethod.GET, "/memories/a", "alice", null).getBody().path("text").asText()).isEqualTo("choir");
    }
    @Test void failedGenerationOrEmbeddingCannotPartiallyUpdateMemory() {
        create("a", "key"); modelStatus = 503;
        assertThat(call(HttpMethod.PUT, "/memories/a", "alice", Map.of("text", "choir", "version", 1)).getStatusCode().value()).isEqualTo(503);
        modelStatus = 200; invalidVector = true;
        assertThat(call(HttpMethod.PUT, "/memories/a", "alice", Map.of("text", "choir", "version", 1)).getStatusCode().value()).isEqualTo(502);
        invalidVector = false; invalidLabels = true;
        assertThat(search("alice", HcrApi.Mode.hybrid, "key", 5).getStatusCode().value()).isEqualTo(502);
        assertThat(call(HttpMethod.GET, "/memories/a", "alice", null).getBody().path("version").asInt()).isEqualTo(1);
        assertThat(search("alice", HcrApi.Mode.semantic, "key", 5).getBody().path("results").size()).isEqualTo(1);
    }
    @ParameterizedTest @ValueSource(strings = {"{}", "{\"query\":\"\",\"mode\":\"semantic\"}",
            "{\"query\":\"x\",\"mode\":\"other\"}", "{\"query\":\"x\",\"mode\":\"semantic\",\"top_k\":0}",
            "{\"query\":\"x\",\"mode\":\"semantic\",\"top_k\":6}",
            "{\"query\":\"x\",\"mode\":\"semantic\",\"top_k\":1.5}",
            "{\"query\":\"x\",\"mode\":\"semantic\",\"top_k\":\"2\"}", "not json"})
    void validatesRequests(String body) { assertThat(call(HttpMethod.POST, "/search", "alice", body).getStatusCode().value()).isEqualTo(400); }
    @Test void validatesWriteBodiesAndMissingRecords() {
        assertThat(call(HttpMethod.POST, "/memories", "alice", Map.of("memory_id", "bad/id", "text", "ok")).getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.POST, "/memories", "alice", Map.of("memory_id", "a", "text", " ")).getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.PUT, "/memories/a", "alice", Map.of("text", "x")).getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.PUT, "/memories/a", "alice", Map.of("text", "x", "version", 1.5)).getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, "/memories/missing", "alice", null).getStatusCode().value()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/memories", "alice", Map.of("memory_id", "a", "text", "x".repeat(4001))).getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.POST, "/search", "alice", Map.of("query", "x".repeat(4001), "mode", "semantic")).getStatusCode().value()).isEqualTo(400);
        assertThat(GENERATIONS.get()).isZero();
    }
    @Test void rejectsMissingForgedAndExpiredServiceTokens() {
        for (String token : List.of("", "forged", new ServiceJwtProvider("stage3-test-only-secret-at-least-32-bytes", "", "jarvis-internal", "jarvis-services", -10, true, true).createToken("old", List.of("SVC_INTERNAL")))) {
            var headers = new HttpHeaders(); headers.set("X-Service-Token", token); headers.set("X-User-Id", "alice");
            var response = http.exchange("/api/v1/memory/hcr/memories/a", HttpMethod.GET, new HttpEntity<>(headers), String.class);
            assertThat(response.getStatusCode().value()).isIn(401, 403);
        }
    }
    @Test void aggregatesBeforeLimitAndChecksAllNinePairsWithHandCalculatedCosine() {
        var x = HcrEmbeddingsTest.vector(1, 0); var y = HcrEmbeddingsTest.vector(0, 1);
        repository.create("alice", "a", "first", List.of("c1", "c2"), List.of("l1", "l2", "l3"), List.of(x, x), List.of(HcrEmbeddingsTest.vector(-1, 0), HcrEmbeddingsTest.vector(0, -1), y));
        repository.create("alice", "b", "second", List.of("c"), List.of("l1", "l2", "l3"), List.of(HcrEmbeddingsTest.vector(.8f, .6f)), Collections.nCopies(3, HcrEmbeddingsTest.vector(.8f, .6f)));
        assertThat(repository.search("alice", List.of(x), false)).extracting(HcrApi.Candidate::memoryId).containsExactly("a", "b");
        var classified = repository.search("alice", List.of(x, x, y), true);
        assertThat(classified).extracting(HcrApi.Candidate::memoryId).containsExactly("a", "b");
        assertThat(classified.get(0).score()).isEqualTo(1);
        assertThat(classified.get(1).score()).isCloseTo(.8, within(1e-6));
    }
    @Test void rollsBackOnDatabaseFailureAndReturnsSafe503() {
        create("a", "key");
        // A real DB constraint failure occurs after the UPDATE and DELETE, proving transaction rollback.
        assertThatThrownBy(() -> repository.update("alice", "a", "choir", 1, List.of(""), List.of("a", "b", "c"),
                List.of(HcrEmbeddingsTest.vector(1, 0)), Collections.nCopies(3, HcrEmbeddingsTest.vector(1, 0)))).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(repository.get("alice", "a").version()).isEqualTo(1);
        jdbc.execute("ALTER TABLE hcr_memory_representation RENAME TO hcr_temporarily_unavailable");
        try {
            var response = search("alice", HcrApi.Mode.semantic, "key", 5);
            assertThat(response.getStatusCode().value()).isEqualTo(503);
            assertThat(response.getBody().path("message").asText()).isEqualTo("Database is unavailable");
        } finally { jdbc.execute("ALTER TABLE hcr_temporarily_unavailable RENAME TO hcr_memory_representation"); }
    }
    @Test void repositoryChecksConcurrentVersionAndMissingRecord() {
        var v = Collections.nCopies(3, HcrEmbeddingsTest.vector(1, 0));
        create("a", "key");
        assertThatThrownBy(() -> repository.update("alice", "a", "new", 2, List.of("x"), List.of("a", "b", "c"), List.of(v.get(0)), v)).isInstanceOfSatisfying(HcrException.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> repository.update("bob", "a", "new", 1, List.of("x"), List.of("a", "b", "c"), List.of(v.get(0)), v)).isInstanceOfSatisfying(HcrException.class, e -> assertThat(e.status()).isEqualTo(404));
        assertThatThrownBy(() -> repository.search("alice", List.of(), true)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
    @ParameterizedTest @EnumSource(HcrApi.Mode.class)
    void apiMatchesAllFrozenPilotRankings(HcrApi.Mode mode) throws Exception {
        Path root = Path.of("../..").toAbsolutePath().normalize();
        Path prepared = root.resolve("docs/research/hcr/results/prepared-v2");
        try (var memories = Files.list(prepared.resolve("memories"))) {
            for (Path path : memories.sorted().toList()) {
                var m = JSON.readTree(path.toFile());
                repository.create("alice", m.path("memory_id").asText(), m.path("text").asText(), strings(m.path("chunks")),
                        strings(m.path("classification").path("classifications")), vectors(m.path("embeddings")), vectors(m.path("classification_embeddings")));
            }
        }
        var expected = JSON.readTree(root.resolve("docs/research/hcr/results/run-v2/rankings.json").toFile());
        for (JsonNode run : expected) {
            if (!run.path("mode").asText().equals(mode.name())) { continue; }
            var query = JSON.readTree(prepared.resolve("queries/" + run.path("query_id").asText() + ".json").toFile());
            String text = query.path("query").asText();
            VECTORS.put(text, floatVector(query.path("embedding")));
            var labels = strings(query.path("classification").path("classifications")); LABELS.put(text, labels);
            for (int i = 0; i < 3; i++) { VECTORS.put(labels.get(i), floatVector(query.path("classification_embeddings").get(i))); }
            var response = search("alice", mode, text, 5);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            var actual = response.getBody().path("results"); var wanted = run.path("results");
            assertThat(actual.size()).isEqualTo(wanted.size());
            for (int i = 0; i < wanted.size(); i++) {
                assertThat(actual.get(i).path("memory_id")).isEqualTo(wanted.get(i).path("memory_id"));
                assertThat(actual.get(i).path("rank")).isEqualTo(wanted.get(i).path("rank"));
                assertThat(actual.get(i).path("score").asDouble()).isCloseTo(wanted.get(i).path("score").asDouble(), within(2e-6));
                assertThat(actual.get(i).path("text").asText()).isEqualTo(repository.get("alice", wanted.get(i).path("memory_id").asText()).text());
            }
        }
    }
    static List<String> strings(JsonNode array) { var result = new ArrayList<String>(); array.forEach(v -> result.add(v.asText())); return result; }
    static List<Float> floatVector(JsonNode array) { var result = new ArrayList<Float>(); array.forEach(v -> result.add((float) v.asDouble())); return result; }
    static List<List<Float>> vectors(JsonNode array) { var result = new ArrayList<List<Float>>(); array.forEach(v -> result.add(floatVector(v))); return result; }
}
