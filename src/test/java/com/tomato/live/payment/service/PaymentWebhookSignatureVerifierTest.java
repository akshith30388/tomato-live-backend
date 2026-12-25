package com.tomato.live.payment.service;

import com.tomato.live.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaymentWebhookSignatureVerifierTest {
    private static final String SECRET = "local-test-webhook-secret";
    private static final Instant NOW = Instant.parse("2026-01-10T12:00:00Z");

    private final PaymentWebhookSignatureVerifier verifier =
            new PaymentWebhookSignatureVerifier(
                    SECRET, Duration.ofMinutes(5),
                    Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsSignatureOverExactRawBody() {
        byte[] rawBody = """
                {"eventId":"evt-1", "type":"payment.succeeded"}
                """.getBytes(StandardCharsets.UTF_8);
        String signature = sign(NOW.getEpochSecond(), rawBody);

        assertDoesNotThrow(() -> verifier.verify(signature, rawBody));
    }

    @Test
    void rejectsSignatureWhenRawBodyChanges() {
        byte[] signedBody = "{\"eventId\":\"evt-1\"}"
                .getBytes(StandardCharsets.UTF_8);
        byte[] receivedBody = "{\"eventId\": \"evt-1\"}"
                .getBytes(StandardCharsets.UTF_8);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> verifier.verify(sign(NOW.getEpochSecond(), signedBody),
                        receivedBody));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
        assertEquals("INVALID_PAYMENT_SIGNATURE", exception.getErrorCode());
    }

    @Test
    void rejectsTimestampOutsideReplayWindow() {
        long expiredTimestamp = NOW.minusSeconds(301).getEpochSecond();

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> verifier.verify(sign(expiredTimestamp, new byte[0]),
                        new byte[0]));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
        assertEquals("PAYMENT_WEBHOOK_TIMESTAMP_EXPIRED",
                exception.getErrorCode());
    }

    @Test
    void signsTheTimestampTextExactly() {
        String timestampText = "0" + NOW.getEpochSecond();
        byte[] body = "{\"eventId\":\"evt-1\"}"
                .getBytes(StandardCharsets.UTF_8);
        String signature = "t=" + timestampText + ",v1="
                + hmac(timestampText, body);

        assertDoesNotThrow(() -> verifier.verify(signature, body));
    }

    @Test
    void rejectsMalformedSignatureHeader() {
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> verifier.verify("v1=bad", new byte[0]));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
    }

    private String sign(long timestamp, byte[] body) {
        String timestampText = Long.toString(timestamp);
        return "t=" + timestampText + ",v1=" + hmac(timestampText, body);
    }

    private String hmac(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(body);
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}
