package vn.weathergis.alert.ai;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

class DeepSeekCompletionTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void deepSeekUsesBearerAndJsonChatCompletion() throws Exception {
        WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        try {
            var settings = new GeminiProperties();
            settings.setDeepseekApiKey("test-only");
            settings.validate();
            server.stubFor(
                    post("/chat/completions")
                            .willReturn(
                                    okJson(
                                            """
                    {"model":"deepseek-flash","choices":[{"finish_reason":"stop","message":{"content":"{}"}}],
                     "usage":{"total_tokens":24}}
                    """)));
            String body =
                    StructuredCompletion.request(
                                    WebClient.create(server.baseUrl()),
                                    settings,
                                    "Return JSON",
                                    "[FACTUAL_SYSTEM_DATA]{}[/FACTUAL_SYSTEM_DATA]",
                                    256)
                            .retrieve()
                            .bodyToMono(String.class)
                            .block();
            server.verify(
                    postRequestedFor(urlEqualTo("/chat/completions"))
                            .withHeader("Authorization", equalTo("Bearer test-only"))
                            .withRequestBody(matchingJsonPath("$.model", equalTo("deepseek-flash")))
                            .withRequestBody(
                                    matchingJsonPath(
                                            "$.response_format.type", equalTo("json_object")))
                            .withRequestBody(
                                    matchingJsonPath(
                                            "$.messages[1].content",
                                            containing("[FACTUAL_SYSTEM_DATA]")))
                            .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("256"))));
            assertThat(StructuredCompletion.parse(mapper.readTree(body), true))
                    .isEqualTo(new StructuredCompletion("deepseek-flash", "{}", 24, false));
        } finally {
            server.stop();
        }
    }

    @Test
    void unfinishedOrFilteredChoicesCannotProduceAnAnswer() throws Exception {
        for (String finish : new String[] {"length", "content_filter"}) {
            var reply =
                    StructuredCompletion.parse(
                            mapper.readTree(
                                    """
                    {"choices":[{"finish_reason":"%s","message":{"content":"{}"}}]}
                    """
                                            .formatted(finish)),
                            true);
            assertThat(reply.content()).isNull();
            assertThat(reply.blocked()).isEqualTo(finish.equals("content_filter"));
        }
    }
}
