package vn.weathergis.chat.ai;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.channel.ChannelOption;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import vn.weathergis.alert.ai.GeminiProperties;
import vn.weathergis.alert.ai.StructuredCompletion;
import vn.weathergis.chat.config.ChatReplyProperties;

/**
 * Chat-side Gemini HTTP client (W5-04 §8.1, hardened W4 GeminiClient pattern; the W4 class itself
 * is untouched). Shares {@code weathergis.ai.gemini.*} configuration, adds chat-only
 * maxOutputTokens and usageMetadata token parsing. No in-request retry; invoke outside any database
 * transaction. Disabled or missing key/model yields DISABLED without any network call (D5
 * fallback-first).
 */
@Service
public class ChatGeminiClient {

    private static final Logger LOG = LoggerFactory.getLogger(ChatGeminiClient.class);
    private final GeminiProperties properties;
    private final ChatReplyProperties replyProperties;
    private final ChatPromptBuilder promptBuilder;
    private final ObjectMapper mapper;
    private final WebClient client;

    public ChatGeminiClient(
            GeminiProperties properties,
            ChatReplyProperties replyProperties,
            ChatPromptBuilder promptBuilder,
            ObjectMapper mapper) {
        this.properties = properties;
        this.replyProperties = replyProperties;
        this.promptBuilder = promptBuilder;
        this.mapper =
                mapper.copy()
                        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.replyProperties.validate();
        if (usable()) {
            properties.validate();
            HttpClient http =
                    HttpClient.create()
                            .disableRetry(true)
                            .followRedirect(false)
                            .option(
                                    ChannelOption.CONNECT_TIMEOUT_MILLIS,
                                    Math.toIntExact(properties.getConnectTimeout().toMillis()));
            this.client =
                    WebClient.builder()
                            .baseUrl(properties.getBaseUrl())
                            .clientConnector(new ReactorClientHttpConnector(http))
                            .codecs(
                                    c ->
                                            c.defaultCodecs()
                                                    .maxInMemorySize(
                                                            properties.getMaxResponseBytes()))
                            .build();
        } else {
            this.client = null;
        }
    }

    /** Invoke on a non-reactor worker thread, outside a database transaction. */
    public ChatGeminiResult generate(String userPrompt) {
        long start = System.nanoTime();
        if (!usable() || client == null) {
            return result(null, ChatGeminiResult.Outcome.DISABLED, null, 0, start, null);
        }
        try {
            Response response =
                    StructuredCompletion.request(
                                    client,
                                    properties,
                                    promptBuilder.instruction(),
                                    userPrompt,
                                    replyProperties.getMaxOutputTokens())
                            .exchangeToMono(
                                    r -> {
                                        int status = r.statusCode().value();
                                        if (status < 200 || status >= 300) {
                                            return r.releaseBody()
                                                    .thenReturn(
                                                            new Response(
                                                                    null,
                                                                    httpOutcome(status),
                                                                    null,
                                                                    0,
                                                                    status));
                                        }
                                        return r.bodyToMono(byte[].class)
                                                .defaultIfEmpty(new byte[0])
                                                .map(bytes -> parse(bytes, status));
                                    })
                            .timeout(properties.getRequestTimeout())
                            .block();
            return result(
                    response.text(),
                    response.outcome(),
                    response.model(),
                    response.tokens(),
                    start,
                    response.status());
        } catch (RuntimeException e) {
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            ChatGeminiResult.Outcome outcome =
                    root instanceof TimeoutException
                            ? ChatGeminiResult.Outcome.TIMEOUT
                            : root instanceof DataBufferLimitException
                                    ? ChatGeminiResult.Outcome.INVALID_RESPONSE
                                    : ChatGeminiResult.Outcome.NETWORK_ERROR;
            return result(null, outcome, null, 0, start, null);
        }
    }

    private boolean usable() {
        return properties.isEnabled()
                && properties.getApiKey() != null
                && !properties.getApiKey().isBlank()
                && properties.getModel() != null
                && !properties.getModel().isBlank();
    }

    private Response parse(byte[] bytes, int status) {
        try {
            JsonNode root = mapper.readTree(bytes);
            if (root == null) {
                return new Response(
                        null, ChatGeminiResult.Outcome.INVALID_RESPONSE, null, 0, status);
            }
            StructuredCompletion completion =
                    StructuredCompletion.parse(root, properties.usesDeepSeek());
            String model = completion.model();
            if (completion.blocked())
                return new Response(null, ChatGeminiResult.Outcome.BLOCKED, model, 0, status);
            if (completion.content() == null || completion.content().isBlank())
                return new Response(
                        null, ChatGeminiResult.Outcome.INVALID_RESPONSE, model, 0, status);
            JsonNode output = mapper.readTree(completion.content());
            if (output == null || !output.isObject()) {
                return new Response(
                        null, ChatGeminiResult.Outcome.INVALID_RESPONSE, model, 0, status);
            }
            return new Response(
                    completion.content(),
                    ChatGeminiResult.Outcome.ANSWER,
                    model,
                    completion.tokens(),
                    status);
        } catch (Exception e) {
            return new Response(null, ChatGeminiResult.Outcome.INVALID_RESPONSE, null, 0, status);
        }
    }

    private ChatGeminiResult.Outcome httpOutcome(int status) {
        if (status == 401 || status == 403) {
            return ChatGeminiResult.Outcome.UPSTREAM_AUTH_ERROR;
        }
        if (status == 429) {
            return ChatGeminiResult.Outcome.RATE_LIMITED;
        }
        return ChatGeminiResult.Outcome.UPSTREAM_HTTP_ERROR;
    }

    private ChatGeminiResult result(
            String text,
            ChatGeminiResult.Outcome outcome,
            String model,
            int tokens,
            long start,
            Integer status) {
        Duration duration = Duration.ofNanos(System.nanoTime() - start);
        LOG.info(
                "AI chat model={} prompt={} durationMs={} outcome={} status={} tokens={}",
                model,
                ChatPromptBuilder.VERSION,
                duration.toMillis(),
                outcome,
                status,
                tokens);
        return new ChatGeminiResult(outcome, text, model, tokens, duration, status);
    }

    private record Response(
            String text, ChatGeminiResult.Outcome outcome, String model, int tokens, int status) {}
}
