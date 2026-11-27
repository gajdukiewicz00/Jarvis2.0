package org.jarvis.memory.hcr;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import java.io.IOException;
import java.time.Duration;
import java.util.*;

/** Thin transport to the existing local model, with the research prompts and grammar. */
@Component
public class ClassificationClient {
    private final RestClient client;
    private final String model;
    private final JsonNode prompts;
    private final JsonNode protocol;
    private final ObjectMapper json = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public ClassificationClient(@Value("${memory.hcr.llm-url:http://127.0.0.1:11434}") String url,
                                @Value("${memory.hcr.model:qwen3-coder:30b-16k}") String model,
                                @Value("${memory.hcr.timeout-ms:300000}") long timeoutMs) throws IOException {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.model = model;
        try (var input = new ClassPathResource("hcr/prompts.json").getInputStream()) { prompts = json.readTree(input); }
        try (var input = new ClassPathResource("hcr/protocol.json").getInputStream()) { protocol = json.readTree(input); }
    }

    public List<String> classify(String text, boolean query) {
        String response;
        try {
            response = client.post().uri("/v1/chat/completions").body(Map.of(
                    "model", model, "temperature", 0, "max_tokens", 256, "stream", false,
                    "messages", List.of(Map.of("role", "system", "content", prompts.path(query ? "query" : "memory").asText()),
                            Map.of("role", "user", "content", text.contains("/no_think") ? text : text + " /no_think")),
                    "response_format", protocol.path("generation").path("response_format")))
                    .retrieve().body(String.class);
        } catch (RestClientException e) { throw HcrException.unavailable("Classification provider"); }
        try {
            JsonNode envelope = json.readTree(response);
            if (!model.equals(envelope.path("model").asText())) { throw HcrException.invalidModelOutput(); }
            JsonNode content = envelope.path("choices").path(0).path("message").path("content");
            if (!content.isTextual()) { throw HcrException.invalidModelOutput(); }
            JsonNode payload = json.readTree(content.textValue());
            if (!payload.isObject() || payload.size() != 1 || !payload.has("classifications")) {
                throw HcrException.invalidModelOutput();
            }
            JsonNode values = payload.get("classifications");
            if (!values.isArray() || values.size() != 3) { throw HcrException.invalidModelOutput(); }
            List<String> result = new ArrayList<>();
            for (JsonNode value : values) {
                if (!value.isTextual() || value.textValue().isBlank()) { throw HcrException.invalidModelOutput(); }
                result.add(value.textValue().strip());
            }
            if (new HashSet<>(result).size() != 3) { throw HcrException.invalidModelOutput(); }
            return List.copyOf(result);
        } catch (HcrException e) { throw e; }
        catch (Exception e) { throw HcrException.invalidModelOutput(); }
    }
}
