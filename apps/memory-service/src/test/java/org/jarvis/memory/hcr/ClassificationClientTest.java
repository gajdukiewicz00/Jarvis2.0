package org.jarvis.memory.hcr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class ClassificationClientTest {
    HttpServer server;
    ClassificationClient client;
    final ObjectMapper json = new ObjectMapper();
    String raw = "{\"classifications\":[\" one \",\"two\",\"three\"]}";
    String model = "test-model";
    int status = 200;
    final AtomicReference<String> request = new AtomicReference<>();
    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", e -> {
            request.set(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = json.writeValueAsBytes(Map.of("model", model, "choices", List.of(Map.of("message", Map.of("content", raw)))));
            e.getResponseHeaders().set("Content-Type", "application/json"); e.sendResponseHeaders(status, body.length);
            try (var out = e.getResponseBody()) { out.write(body); }
        });
        server.start(); client = new ClassificationClient("http://127.0.0.1:" + server.getAddress().getPort(), "test-model", 1000);
    }
    @AfterEach void close() { server.stop(0); }
    @Test void sendsFrozenPromptsSchemaAndDecodingParameters() throws Exception {
        assertThat(client.classify("memory", false)).containsExactly("one", "two", "three");
        var body = json.readTree(request.get());
        assertThat(body.path("max_tokens").asInt()).isEqualTo(256);
        assertThat(body.path("temperature").asInt()).isZero();
        assertThat(body.path("messages").get(0).path("content").asText()).contains("записи долговременной памяти");
        assertThat(body.path("messages").get(1).path("content").asText()).isEqualTo("memory /no_think");
        assertThat(body.path("response_format").path("type").asText()).isEqualTo("json_schema");
        client.classify("query", true);
        assertThat(json.readTree(request.get()).path("messages").get(0).path("content").asText()).contains("поискового запроса");
    }
    @ParameterizedTest @ValueSource(strings = {"not json", "[]", "{}", "null", "{\"classifications\":null}",
            "{\"classifications\":[\"a\",\"b\"]}", "{\"classifications\":[\"a\",null,\"c\"]}",
            "{\"classifications\":[\"a\",42,\"c\"]}", "{\"classifications\":[\"a\",\" \",\"c\"]}",
            "{\"classifications\":[\"a\",\" a \",\"c\"]}", "{\"classifications\":[\"a\",\"b\",\"c\"],\"extra\":1}",
            "{\"classifications\":[\"a\",\"b\",\"c\"],\"classifications\":[\"d\",\"e\",\"f\"]}",
            "{\"classifications\":[\"a\",\"b\",\"c\"]} {}"})
    void rejectsMalformedOutputWithoutRepair(String value) {
        raw = value;
        assertThatThrownBy(() -> client.classify("input", true)).isInstanceOfSatisfying(HcrException.class,
                e -> assertThat(e.status()).isEqualTo(502));
    }
    @Test void rejectsUnexpectedModel() { model = "other"; assertThatThrownBy(() -> client.classify("x", true)).isInstanceOf(HcrException.class); }
    @Test void mapsProviderFailureTo503() { status = 503; assertThatThrownBy(() -> client.classify("x", true)).isInstanceOfSatisfying(HcrException.class, e -> assertThat(e.status()).isEqualTo(503)); }
    @Test void mapsConnectionFailureTo503() { server.stop(0); assertThatThrownBy(() -> client.classify("x", true)).isInstanceOfSatisfying(HcrException.class, e -> assertThat(e.status()).isEqualTo(503)); }
}
