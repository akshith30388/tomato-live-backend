package com.tomato.live.payment.service;

import com.tomato.live.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class PaymentWebhookSignatureVerifier {
    private static final Pattern SIGNATURE_PATTERN =
            Pattern.compile("t=(\\d+),v1=([0-9a-fA-F]{64})");
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final String secret;
    private final Duration timestampTolerance;
    private final Clock clock;

    @Autowired
    public PaymentWebhookSignatureVerifier(
            @Value("${app.payment.webhook-secret:}") String secret,
            @Value("${app.payment.timestamp-tolerance-seconds:300}")
            long timestampToleranceSeconds) {
        this(secret, Duration.ofSeconds(timestampToleranceSeconds), Clock.systemUTC());
    }

    PaymentWebhookSignatureVerifier(String secret,
                                    Duration timestampTolerance,
                                    Clock clock) {
        if (timestampTolerance.isNegative()) {
            throw new IllegalArgumentException(
                    "Payment webhook timestamp tolerance cannot be negative");
        }
        this.secret = secret;
        this.timestampTolerance = timestampTolerance;
        this.clock = clock;
    }

    public void verify(String signatureHeader, byte[] rawBody) {
        if (secret == null || secret.isBlank()) {
            throw new BusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PAYMENT_WEBHOOK_NOT_CONFIGURED",
                    "Payment webhook is not configured");
        }
        Matcher matcher = signatureHeader == null
                ? SIGNATURE_PATTERN.matcher("")
                : SIGNATURE_PATTERN.matcher(signatureHeader);
        if (!matcher.matches()) {
            throw invalidSignature();
        }

        long timestamp;
        try {
            timestamp = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException exception) {
            throw invalidSignature();
        }

        long now = clock.instant().getEpochSecond();
        long toleranceSeconds = timestampTolerance.getSeconds();
        if (timestamp < now - toleranceSeconds
                || timestamp > now + toleranceSeconds) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "PAYMENT_WEBHOOK_TIMESTAMP_EXPIRED",
                    "Payment webhook timestamp is outside the allowed window");
        }

        byte[] expectedDigest = calculateDigest(matcher.group(1), rawBody);
        byte[] receivedDigest = HexFormat.of().parseHex(matcher.group(2));
        if (!MessageDigest.isEqual(expectedDigest, receivedDigest)) {
            throw invalidSignature();
        }
    }

    private byte[] calculateDigest(String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(
                    secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(rawBody);
            return mac.doFinal();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(
                    "HMAC-SHA256 is unavailable", exception);
        }
    }

    private BusinessException invalidSignature() {
        return new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_PAYMENT_SIGNATURE",
                "Payment webhook signature is invalid");
    }
}
