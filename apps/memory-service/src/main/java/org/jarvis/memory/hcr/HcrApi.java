package org.jarvis.memory.hcr;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.util.List;

/** HTTP contracts for the controlled three-mode experiment. */
public final class HcrApi {
    private HcrApi() { }
    public enum Mode { semantic, classification, hybrid }
    public record WriteRequest(@JsonProperty("memory_id") @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String memoryId,
                               @NotBlank @Size(max = 4000) String text) { }
    public record UpdateRequest(@NotBlank @Size(max = 4000) String text,
                                @NotNull @Min(1) @JsonDeserialize(using = StrictLong.class) Long version) { }
    public record SearchRequest(@NotBlank @Size(max = 4000) String query, @NotNull Mode mode,
                                @JsonProperty("top_k") @Min(1) @Max(5) @JsonDeserialize(using = StrictInteger.class) Integer topK) {
        public int limit() { return topK == null ? 5 : topK; }
    }
    public record Memory(@JsonProperty("memory_id") String memoryId, String text, long version) { }
    public record Candidate(String memoryId, double score) { }
    public record Hit(@JsonProperty("memory_id") String memoryId, String text, int rank, double score) { }
    public record SearchResponse(Mode mode, @JsonProperty("top_k") int topK, List<Hit> results) { }
    public record Error(String code, String message) { }
    /** Reject coercion of fractional numbers or strings, keeping the OpenAPI integer contract. */
    public static class StrictInteger extends JsonDeserializer<Integer> {
        @Override public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) { throw JsonMappingException.from(parser, "Integer required"); }
            return parser.getIntValue();
        }
    }
    public static class StrictLong extends JsonDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) { throw JsonMappingException.from(parser, "Integer required"); }
            return parser.getLongValue();
        }
    }
}
