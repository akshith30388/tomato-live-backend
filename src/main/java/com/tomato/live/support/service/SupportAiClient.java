package com.tomato.live.support.service;

public interface SupportAiClient {
    String generateAnswer(String question, SupportContext context);
}
