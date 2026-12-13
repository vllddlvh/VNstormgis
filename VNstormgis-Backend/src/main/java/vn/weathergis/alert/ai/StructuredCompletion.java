package vn.weathergis.alert.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

/** Transport envelope only. Callers validate the JSON content against their own factual schema. */
public record StructuredCompletion(String model, String content, int tokens, boolean blocked) {
    public static WebClient.RequestHeadersSpec<?> request(
            WebClient client,
            GeminiProperties settings,
            String instruction,
            String prompt,
            int maxTokens) {
        if (settings.usesDeepSeek()) {
            return client.post()
                    .uri("/chat/completions")
                    .headers(headers -> headers.setBearerAuth(settings.getApiKey()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(
                            Map.of(
                                    "model",
                                    settings.getModel(),
                                    "messages",
                                    List.of(
                                            Map.of("role", "system", "content", instruction),
                                            Map.of("role", "user", "content", prompt)),
                                    "response_format",
                                    Map.of("type", "json_object"),
                                    "thinking",
                                    Map.of("type", "disabled"),
                                    "temperature",
                                    0.2,
                                    "max_tokens",
                                    maxTokens));
        }
        return client.post()
                .uri("/v1beta/models/{model}:generateContent", settings.getModel())
                .header("x-goog-api-key", settings.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        Map.of(
                                "systemInstruction",
                                Map.of("parts", List.of(Map.of("text", instruction))),
                                "contents",
                                List.of(
                                        Map.of(
                                                "role",
                                                "user",
                                                "parts",
                                                List.of(Map.of("text", prompt)))),
                                "generationConfig",
                                Map.of(
                                        "temperature",
                                        0.2,
                                        "responseMimeType",
                                        "application/json",
                                        "candidateCount",
                                        1,
                                        "maxOutputTokens",
                                        maxTokens)));
    }

    public static StructuredCompletion parse(JsonNode root, boolean deepSeek) {
        if (deepSeek) {
            String model = root.path("model").textValue();
            JsonNode choices = root.path("choices");
            JsonNode choice = choices.path(0);
            String finish = choice.path("finish_reason").asText();
            String content =
                    choices.isArray() && choices.size() == 1 && finish.equals("stop")
                            ? choice.path("message").path("content").textValue()
                            : null;
            return new StructuredCompletion(
                    model,
                    content,
                    tokens(root.path("usage").path("total_tokens")),
                    finish.equals("content_filter"));
        }
        String model = root.path("modelVersion").textValue();
        String reason = root.path("promptFeedback").path("blockReason").asText("");
        JsonNode candidates = root.path("candidates");
        JsonNode candidate = candidates.path(0);
        String finish = candidate.path("finishReason").asText();
        boolean blocked =
                (!reason.isBlank() && !reason.equals("BLOCK_REASON_UNSPECIFIED"))
                        || Set.of("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT")
                                .contains(finish);
        JsonNode parts = candidate.path("content").path("parts");
        if (blocked
                || !candidates.isArray()
                || candidates.size() != 1
                || !finish.equals("STOP")
                || !parts.isArray()) {
            return new StructuredCompletion(model, null, 0, blocked);
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : parts) {
            if (!part.path("thought").asBoolean(false) && part.path("text").isTextual()) {
                text.append(part.path("text").textValue());
            }
        }
        return new StructuredCompletion(
                model,
                text.toString(),
                tokens(root.path("usageMetadata").path("totalTokenCount")),
                false);
    }

    private static int tokens(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0
                ? value.intValue()
                : 0;
    }
}
