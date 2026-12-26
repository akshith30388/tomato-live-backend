package com.tomato.live.support.service;

public class SupportProviderException extends RuntimeException {
    public SupportProviderException(String message) {
        super(message);
    }

    public SupportProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
