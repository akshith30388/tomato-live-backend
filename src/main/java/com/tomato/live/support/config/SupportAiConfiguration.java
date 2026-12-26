package com.tomato.live.support.config;

import com.tomato.live.support.service.OpenAiCompatibleSupportAiClient;
import com.tomato.live.support.service.SupportAiClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;

@Configuration
@EnableConfigurationProperties(SupportAiProperties.class)
public class SupportAiConfiguration {
    @Bean
    @ConditionalOnProperty(
            prefix = "app.support.ai", name = "enabled", havingValue = "true")
    SupportAiClient supportAiClient(SupportAiProperties properties,
                                    JsonMapper jsonMapper) {
        validateBaseUrl(properties.baseUrl());
        if (properties.model() == null || properties.model().isBlank()) {
            throw new IllegalStateException(
                    "app.support.ai.model must be set when AI support is enabled");
        }
        SimpleClientHttpRequestFactory requestFactory =
                new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(timeoutMillis(
                properties.connectTimeout(), "connectTimeout"));
        requestFactory.setReadTimeout(timeoutMillis(
                properties.responseTimeout(), "responseTimeout"));
        RestClient restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
        return new OpenAiCompatibleSupportAiClient(
                restClient, properties, jsonMapper);
    }

    private int timeoutMillis(Duration timeout, String propertyName) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()
                || timeout.toMillis() < 1
                || timeout.toMillis() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "app.support.ai." + propertyName
                            + " must be a positive duration within the supported range");
        }
        return Math.toIntExact(timeout.toMillis());
    }

    private void validateBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException(
                    "app.support.ai.base-url must be an HTTP(S) URL");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "app.support.ai.base-url must be an HTTP(S) URL");
        }
        if (!uri.isAbsolute()
                || (!"http".equalsIgnoreCase(uri.getScheme())
                && !"https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null
                || uri.getUserInfo() != null) {
            throw new IllegalStateException(
                    "app.support.ai.base-url must be an HTTP(S) URL without embedded credentials");
        }
    }
}
