package io.keyvault.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/**
 * A local, offline stand-in for an upstream AI provider. It exists so the full gateway path
 * (auth, policy, credential injection, usage accounting) can be demonstrated without real
 * provider keys. Enabled only with {@code keyvault.mock-provider.enabled=true}.
 */
@RestController
@RequestMapping("/mock")
@ConditionalOnProperty(name = "keyvault.mock-provider.enabled", havingValue = "true")
public class MockProviderController {

    private final ObjectMapper objectMapper;

    public MockProviderController(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/chat/completions", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> chatCompletions(@RequestBody(required = false) byte[] body) {
        JsonNode request = parse(body);
        String model = request.path("model").asText("mock-fast-1");
        String prompt = lastUserMessage(request);
        int promptTokens = Math.max(8, prompt.length() / 4);
        String content = "KeyVault sandbox response. The gateway authenticated a virtual key, applied policy, "
                + "injected a provider credential server-side, and recorded this usage. "
                + "Echo: " + abbreviate(prompt, 160);
        int completionTokens = Math.max(16, content.length() / 4);

        ObjectNode response = objectMapper.createObjectNode();
        response.put("id", "chatcmpl-mock-" + UUID.randomUUID().toString().substring(0, 12));
        response.put("object", "chat.completion");
        response.put("created", Instant.now().getEpochSecond());
        response.put("model", model);
        ArrayNode choices = response.putArray("choices");
        ObjectNode choice = choices.addObject();
        choice.put("index", 0);
        ObjectNode message = choice.putObject("message");
        message.put("role", "assistant");
        message.put("content", content);
        choice.put("finish_reason", "stop");
        ObjectNode usage = response.putObject("usage");
        usage.put("prompt_tokens", promptTokens);
        usage.put("completion_tokens", completionTokens);
        usage.put("total_tokens", promptTokens + completionTokens);
        response.put("provider", "mock");
        return ResponseEntity.ok(response);
    }

    @PostMapping(value = "/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> messages(@RequestBody(required = false) byte[] body) {
        JsonNode request = parse(body);
        String model = request.path("model").asText("mock-sonnet-1");
        String prompt = lastUserMessage(request);
        int inputTokens = Math.max(8, prompt.length() / 4);
        String content = "Sandbox Anthropic-format response from KeyVault. Echo: " + abbreviate(prompt, 160);
        int outputTokens = Math.max(16, content.length() / 4);

        ObjectNode response = objectMapper.createObjectNode();
        response.put("id", "msg_mock_" + UUID.randomUUID().toString().substring(0, 12));
        response.put("type", "message");
        response.put("role", "assistant");
        response.put("model", model);
        ArrayNode contentArray = response.putArray("content");
        ObjectNode text = contentArray.addObject();
        text.put("type", "text");
        text.put("text", content);
        response.put("stop_reason", "end_turn");
        ObjectNode usage = response.putObject("usage");
        usage.put("input_tokens", inputTokens);
        usage.put("output_tokens", outputTokens);
        return ResponseEntity.ok(response);
    }

    private JsonNode parse(byte[] body) {
        if (body == null || body.length == 0) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }

    private String lastUserMessage(JsonNode request) {
        JsonNode messages = request.path("messages");
        if (messages.isArray()) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                JsonNode message = messages.get(i);
                if ("user".equals(message.path("role").asText())) {
                    JsonNode content = message.path("content");
                    if (content.isTextual()) {
                        return content.asText();
                    }
                    if (content.isArray()) {
                        StringBuilder sb = new StringBuilder();
                        content.forEach(part -> {
                            if (part.has("text")) {
                                sb.append(part.get("text").asText()).append(' ');
                            }
                        });
                        return sb.toString().trim();
                    }
                }
            }
        }
        return "Hello from the KeyVault demo";
    }

    private String abbreviate(String value, int max) {
        if (value == null) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max) + "...";
    }
}
