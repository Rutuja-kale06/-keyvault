package io.keyvault.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class UsageExtractor {

    private final ObjectMapper objectMapper;

    public UsageExtractor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public TokenUsage extract(byte[] body) {
        if (body == null || body.length == 0) {
            return TokenUsage.EMPTY;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode usage = root.path("usage");
            if (usage.isMissingNode() || usage.isNull()) {
                return TokenUsage.EMPTY;
            }
            int prompt = firstInt(usage, "prompt_tokens", "input_tokens", "promptTokens", "input");
            int completion = firstInt(usage, "completion_tokens", "output_tokens", "completionTokens", "output");
            return new TokenUsage(prompt, completion);
        } catch (Exception ex) {
            return TokenUsage.EMPTY;
        }
    }

    public String extractModel(byte[] body) {
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode model = root.get("model");
            return model == null || model.isNull() ? null : model.asText();
        } catch (Exception ex) {
            return null;
        }
    }

    private int firstInt(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isNumber()) {
                return value.asInt();
            }
        }
        return 0;
    }

    public record TokenUsage(int promptTokens, int completionTokens) {
        public static final TokenUsage EMPTY = new TokenUsage(0, 0);
    }
}
