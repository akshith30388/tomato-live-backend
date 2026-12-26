package com.tomato.live.support.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.support.ai")
public record SupportAiProperties(
        boolean enabled,
        String baseUrl,
        String model,
        String apiKey,
        Duration connectTimeout,
        Duration responseTimeout
) {
}
