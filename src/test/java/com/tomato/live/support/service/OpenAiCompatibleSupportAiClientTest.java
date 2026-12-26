package com.tomato.live.support.service;

import com.tomato.live.support.config.SupportAiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;

class OpenAiCompatibleSupportAiClientTest {
    @Test
    void sendsAnOpenAiCompatibleRequestWithTheConfiguredBearerKey() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.baseUrl("http://localhost/v1").build();
        server.expect(requestTo("http://localhost/v1/chat/completions"))
                .andExpect(method(POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-key"))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant",
                          "content":"Order is on its way."}}]}
                        """, MediaType.APPLICATION_JSON));

        SupportAiProperties properties = new SupportAiProperties(
                true, "http://localhost/v1", "test-model", "test-key",
                Duration.ofSeconds(1), Duration.ofSeconds(2));
        OpenAiCompatibleSupportAiClient client =
                new OpenAiCompatibleSupportAiClient(
                        restClient, properties, JsonMapper.builder().build());
        SupportContext context = new SupportContext(List.of(), List.of());

        String answer = client.generateAnswer("Where is my order?", context);

        assertEquals("Order is on its way.", answer);
        server.verify();
    }
}
