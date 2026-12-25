package com.tomato.live.payment.controller;

import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.payment.dto.PaymentWebhookPayload;
import com.tomato.live.payment.dto.PaymentWebhookResponse;
import com.tomato.live.payment.service.PaymentWebhookService;
import com.tomato.live.payment.service.PaymentWebhookSignatureVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments")
public class PaymentWebhookController {
    private final PaymentWebhookSignatureVerifier signatureVerifier;
    private final PaymentWebhookService paymentWebhookService;
    private final JsonMapper jsonMapper;
    private final Validator validator;

    public PaymentWebhookController(
            PaymentWebhookSignatureVerifier signatureVerifier,
            PaymentWebhookService paymentWebhookService,
            JsonMapper jsonMapper,
            Validator validator) {
        this.signatureVerifier = signatureVerifier;
        this.paymentWebhookService = paymentWebhookService;
        this.jsonMapper = jsonMapper;
        this.validator = validator;
    }

    @PostMapping(value = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Receive a signed payment provider webhook")
    @ApiResponses({
            @ApiResponse(responseCode = "200",
                    description = "Webhook processed, ignored, or already handled"),
            @ApiResponse(responseCode = "400", description = "Invalid event payload"),
            @ApiResponse(responseCode = "401",
                    description = "Invalid signature or expired timestamp"),
            @ApiResponse(responseCode = "409",
                    description = "Order or payment data conflicts"),
            @ApiResponse(responseCode = "503",
                    description = "Webhook secret is not configured")
    })
    public PaymentWebhookResponse receive(
            @RequestHeader("X-Signature") String signature,
            @RequestBody byte[] rawBody) {
        signatureVerifier.verify(signature, rawBody);

        PaymentWebhookPayload payload;
        try {
            payload = jsonMapper.readValue(rawBody, PaymentWebhookPayload.class);
        } catch (JacksonException exception) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST, "INVALID_PAYMENT_EVENT",
                    "Payment webhook body is not valid JSON");
        }
        if (payload == null || !validator.validate(payload).isEmpty()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST, "INVALID_PAYMENT_EVENT",
                    "Payment webhook event ID and type are required");
        }
        return paymentWebhookService.process(payload);
    }
}
