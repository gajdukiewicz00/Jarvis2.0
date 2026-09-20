import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jarvis.llm.client.LlmClient;
import org.jarvis.llm.dto.ChatMessageDto;
import org.jarvis.llm.dto.ChatResponseDto;
import org.jarvis.memory.service.ChunkingService;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON-lines adapter to existing production classes, compiled from their source files. */
public final class JarvisBridge {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        // Framework loggers may initialize console appenders on System.out.
        // Keep the wire stream separate before loading either service class.
        PrintStream wire = System.out;
        System.setOut(System.err);
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line; (line = input.readLine()) != null;) {
            Map<String, Object> response;
            try {
                JsonNode request = JSON.readTree(line);
                response = switch (required(request, "op")) {
                    case "chunk" -> chunk(request);
                    case "generate" -> generate(request);
                    default -> throw new IllegalArgumentException("Unknown op: " + request.path("op"));
                };
            } catch (Exception error) {
                response = Map.of("error", error.getClass().getSimpleName() + ": " + error.getMessage());
            }
            wire.println(JSON.writeValueAsString(response));
            wire.flush();
        }
    }

    private static Map<String, Object> chunk(JsonNode request) {
        String text = required(request, "text");
        int size = request.path("chunk_size").asInt(500);
        int overlap = request.path("overlap").asInt(50);
        int minimum = request.path("min_size").asInt(100);
        if (minimum < 1 || size < minimum || overlap < 0 || overlap >= minimum) {
            throw new IllegalArgumentException("Require 0 <= overlap < min_size <= chunk_size");
        }
        ChunkingService chunker = new ChunkingService(size, overlap, minimum);
        String message = "user: " + text;
        List<String> chunks = chunker.chunkConversation(List.of(message));
        // The same short-fact fallback is in MemoryIngestService.createChunks.
        if (chunks.isEmpty()) {
            chunks = List.of(message.trim());
        }
        return Map.of("chunks", chunks);
    }

    private static Map<String, Object> generate(JsonNode request) {
        String baseUrl = required(request, "base_url");
        URI endpoint = URI.create(baseUrl);
        if (!("http".equals(endpoint.getScheme()) || "https".equals(endpoint.getScheme()))
                || !List.of("localhost", "127.0.0.1", "[::1]", "::1").contains(endpoint.getHost())
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("HCR generation requires an explicit local loopback HTTP endpoint");
        }
        String model = required(request, "model");
        int timeoutMs = request.path("timeout_ms").asInt(300_000);
        int maxTokens = request.path("max_tokens").asInt(256);
        double temperature = request.path("temperature").asDouble(0.0);
        if (timeoutMs < 1 || maxTokens < 1 || !Double.isFinite(temperature) || temperature < 0) {
            throw new IllegalArgumentException("Invalid timeout_ms, max_tokens or temperature");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        RestTemplate transport = new RestTemplate(factory);
        JsonNode responseFormat = request.get("response_format");
        if (responseFormat != null && !responseFormat.isNull()) {
            if (!responseFormat.isObject() || !"json_schema".equals(responseFormat.path("type").asText())
                    || !responseFormat.path("json_schema").path("schema").isObject()) {
                throw new IllegalArgumentException("response_format must contain a json_schema object");
            }
            // Preserve the production LlmClient, including its message handling
            // and response parsing. The experiment only adds the frozen JSON
            // grammar to its OpenAI-compatible transport; no response repair.
            transport.getInterceptors().add((httpRequest, body, execution) -> {
                if (!httpRequest.getURI().getPath().endsWith("/v1/chat/completions")) {
                    return execution.execute(httpRequest, body);
                }
                ObjectNode payload = (ObjectNode) JSON.readTree(body);
                payload.set("response_format", responseFormat);
                byte[] constrainedBody = JSON.writeValueAsBytes(payload);
                httpRequest.getHeaders().setContentLength(constrainedBody.length);
                return execution.execute(httpRequest, constrainedBody);
            });
        }
        LlmClient client = new LlmClient(transport, transport, baseUrl.replaceAll("/+$", ""), true, model, "");
        long started = System.nanoTime();
        ChatResponseDto result = client.chat(List.of(
                new ChatMessageDto(ChatMessageDto.Role.SYSTEM, required(request, "system")),
                new ChatMessageDto(ChatMessageDto.Role.USER, required(request, "text"))),
                maxTokens, temperature, "hcr-generation");
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("raw_response", result.getReply());
        response.put("model", result.getModel());
        response.put("usage", result.getTokens());
        response.put("elapsed_ms", (System.nanoTime() - started) / 1_000_000.0);
        return response;
    }

    private static String required(JsonNode request, String key) {
        JsonNode value = request == null ? null : request.get(key);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("Non-empty string required: " + key);
        }
        return value.asText();
    }
}
