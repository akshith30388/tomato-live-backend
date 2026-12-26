package com.tomato.live.support.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.support.dto.SupportChatRequest;
import com.tomato.live.support.dto.SupportChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportServiceTest {
    @Mock
    private SupportContextService contextService;

    @Mock
    private SupportAiClient aiClient;

    @Mock
    private Authentication authentication;

    private final UUID customerId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private SupportService supportService;

    @BeforeEach
    void setUp() {
        supportService = new SupportService(
                contextService, Optional.of(aiClient));
    }

    @Test
    void onlyCustomersCanUseSupportChat() {
        when(authentication.getPrincipal()).thenReturn(
                new AuthenticatedUser(UUID.randomUUID(), "rider@example.com",
                        Role.RIDER));

        assertThrows(BusinessException.class, () -> supportService.chat(
                new SupportChatRequest("Where is my order?", orderId),
                authentication));
        verify(contextService, never()).load(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void returnsAnExplicitLocalFallbackWhenProviderFails() {
        SupportContext context = contextWithOrder();
        when(authentication.getPrincipal()).thenReturn(customer());
        when(contextService.load(customerId, orderId)).thenReturn(context);
        when(aiClient.generateAnswer("Where is my order?", context))
                .thenThrow(new SupportProviderException("provider unavailable"));

        SupportChatResponse response = supportService.chat(
                new SupportChatRequest("Where is my order?", orderId),
                authentication);

        assertEquals(SupportChatResponse.AnswerMode.LOCAL_FALLBACK,
                response.mode());
        assertEquals(
                SupportChatResponse.FallbackReason.PROVIDER_UNAVAILABLE,
                response.fallbackReason());
        assertEquals(orderId.toString().substring(28),
                response.orderReference());
        org.junit.jupiter.api.Assertions.assertTrue(
                response.answer().contains("READY"));
        org.junit.jupiter.api.Assertions.assertTrue(
                response.answer().contains("PENDING"));
    }

    @Test
    void returnsAiAnswerWhenProviderIsAvailable() {
        SupportContext context = contextWithOrder();
        when(authentication.getPrincipal()).thenReturn(customer());
        when(contextService.load(customerId, orderId)).thenReturn(context);
        when(aiClient.generateAnswer("Payment status?", context))
                .thenReturn("Payment is pending.");

        SupportChatResponse response = supportService.chat(
                new SupportChatRequest("Payment status?", orderId), authentication);

        assertEquals("Payment is pending.", response.answer());
        assertEquals(SupportChatResponse.AnswerMode.AI_ASSISTED,
                response.mode());
        assertEquals(SupportChatResponse.FallbackReason.NONE,
                response.fallbackReason());
    }

    @Test
    void reportsMissingOrderInformationWithoutInventingFacts() {
        when(authentication.getPrincipal()).thenReturn(customer());
        when(contextService.load(customerId, null))
                .thenReturn(new SupportContext(List.of(), List.of()));
        SupportService serviceWithoutProvider =
                new SupportService(contextService, Optional.empty());

        SupportChatResponse response = serviceWithoutProvider.chat(
                new SupportChatRequest("Where is my order?", null),
                authentication);

        assertEquals(SupportChatResponse.FallbackReason.AI_DISABLED,
                response.fallbackReason());
        org.junit.jupiter.api.Assertions.assertTrue(
                response.answer().contains("couldn't find an order"));
    }

    @Test
    void declinesUnsupportedQuestionsWithADataBoundaryExplanation() {
        when(authentication.getPrincipal()).thenReturn(customer());
        when(contextService.load(customerId, null))
                .thenReturn(new SupportContext(List.of(), List.of()));
        SupportService serviceWithoutProvider =
                new SupportService(contextService, Optional.empty());

        SupportChatResponse response = serviceWithoutProvider.chat(
                new SupportChatRequest("What is the capital of France?", null),
                authentication);

        org.junit.jupiter.api.Assertions.assertTrue(
                response.answer().contains("can't determine unrelated information"));
        assertEquals(SupportChatResponse.AnswerMode.LOCAL_FALLBACK,
                response.mode());
    }

    private AuthenticatedUser customer() {
        return new AuthenticatedUser(
                customerId, "customer@example.com", Role.CUSTOMER);
    }

    private SupportContext contextWithOrder() {
        return new SupportContext(
                List.of(new SupportContext.OrderSummary(
                        orderId.toString().substring(28),
                        Instant.parse("2026-01-01T10:00:00Z"),
                        "Tomato Kitchen",
                        OrderStatus.READY,
                        PaymentStatus.PENDING,
                        false,
                        new BigDecimal("25.00"),
                        List.of(),
                        "not_assigned",
                        null)),
                List.of());
    }
}
