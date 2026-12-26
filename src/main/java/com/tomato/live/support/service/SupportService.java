package com.tomato.live.support.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.support.dto.SupportChatRequest;
import com.tomato.live.support.dto.SupportChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

@Service
public class SupportService {
    private static final Logger logger =
            LoggerFactory.getLogger(SupportService.class);

    private final SupportContextService contextService;
    private final Optional<SupportAiClient> aiClient;

    public SupportService(SupportContextService contextService,
                          Optional<SupportAiClient> aiClient) {
        this.contextService = contextService;
        this.aiClient = aiClient;
    }

    public SupportChatResponse chat(SupportChatRequest request,
                                    Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal()
                instanceof AuthenticatedUser principal)
                || principal.getRole() != Role.CUSTOMER) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "FORBIDDEN",
                    "Customer role required");
        }

        SupportContext context = contextService.load(
                principal.getId(), request.orderId());
        if (aiClient.isPresent()) {
            try {
                String answer = aiClient.get().generateAnswer(
                        request.message(), context);
                if (StringUtils.hasText(answer)) {
                    return new SupportChatResponse(
                            answer.trim(),
                            request.orderId(),
                            orderReference(context),
                            SupportChatResponse.AnswerMode.AI_ASSISTED,
                            SupportChatResponse.FallbackReason.NONE,
                            Instant.now());
                }
                throw new SupportProviderException(
                        "Support AI provider returned an empty answer");
            } catch (SupportProviderException exception) {
                logger.warn("Support AI provider unavailable; using local fallback");
                return fallback(request, context,
                        SupportChatResponse.FallbackReason.PROVIDER_UNAVAILABLE);
            }
        }
        return fallback(request, context,
                SupportChatResponse.FallbackReason.AI_DISABLED);
    }

    private SupportChatResponse fallback(
            SupportChatRequest request,
            SupportContext context,
            SupportChatResponse.FallbackReason reason) {
        SupportContext.OrderSummary order = context.orders().stream()
                .findFirst()
                .orElse(null);
        String answer;
        if (!isSupportedQuestion(request.message())) {
            answer = "I can help with your order status, payment status, "
                    + "delivery progress, estimated arrival, or menu questions "
                    + "using your recent order data. I can't determine unrelated "
                    + "information from this account.";
        } else if (order == null) {
            answer = "I couldn't find an order in your account yet. "
                    + "I can help with order status, payment status, delivery "
                    + "estimates, or menu questions once order data is available.";
        } else if (isMenuQuestion(request.message())
                && !context.menus().isEmpty()) {
            SupportContext.RestaurantMenu menu = context.menus().getFirst();
            String items = menu.availableItems().stream()
                    .limit(8)
                    .map(item -> item.name() + " (" + item.price() + ")")
                    .reduce((first, second) -> first + ", " + second)
                    .orElse("No available menu items are listed.");
            answer = "Available items from " + menu.restaurantName()
                    + ": " + items + ".";
        } else if (isDelayQuestion(request.message())) {
            answer = classifyDelay(order);
        } else {
            answer = "Order " + order.orderReference() + " is "
                    + order.status() + "; payment is "
                    + order.paymentStatus() + ".";
            if (order.estimatedArrivalTime() != null) {
                answer += " The estimated arrival is "
                        + order.estimatedArrivalTime()
                        + " (an estimate, not a guarantee).";
            } else if (order.trackingState().equals("stale")
                    || order.trackingState().equals("unavailable")) {
                answer += " A current delivery estimate is unavailable.";
            } else if (order.trackingState().equals("not_assigned")) {
                answer += " A rider has not been assigned yet.";
            } else if (order.riderAssigned()) {
                answer += " A rider has been assigned.";
            }
        }
        return new SupportChatResponse(
                answer,
                request.orderId(),
                orderReference(context),
                SupportChatResponse.AnswerMode.LOCAL_FALLBACK,
                reason,
                Instant.now());
    }

    private String classifyDelay(SupportContext.OrderSummary order) {
        if (order.status() == com.tomato.live.common.enums.OrderStatus.DELIVERED) {
            return "Order " + order.orderReference()
                    + " is already DELIVERED. Delay classification: NOT_APPLICABLE.";
        }
        if (order.status() == com.tomato.live.common.enums.OrderStatus.CANCELLED) {
            return "Order " + order.orderReference()
                    + " is CANCELLED. Delay classification: NOT_APPLICABLE.";
        }
        if (order.paymentStatus() != com.tomato.live.common.enums.PaymentStatus.PAID) {
            return "Order " + order.orderReference()
                    + " is delayed because payment is " + order.paymentStatus()
                    + " (not confirmed yet). Delay classification: PAYMENT_NOT_CONFIRMED.";
        }
        if (order.status() == com.tomato.live.common.enums.OrderStatus.PLACED
                || order.status() == com.tomato.live.common.enums.OrderStatus.ACCEPTED) {
            return "Order " + order.orderReference()
                    + " is currently " + order.status()
                    + " and has not been marked READY by the restaurant yet. "
                    + "Delay classification: RESTAURANT_PREPARING.";
        }
        if (!order.riderAssigned() || "not_assigned".equals(order.trackingState())) {
            return "Order " + order.orderReference()
                    + " is " + order.status()
                    + " with no rider assigned yet. "
                    + "Delay classification: NO_RIDER_ASSIGNED.";
        }
        if ("stale".equals(order.trackingState())) {
            return "Order " + order.orderReference()
                    + " has a rider assigned, but the rider's location is stale "
                    + "so current progress cannot be confirmed. "
                    + "Delay classification: STALE_LOCATION.";
        }
        if ("unavailable".equals(order.trackingState())) {
            return "Order " + order.orderReference()
                    + " tracking data is temporarily unavailable. "
                    + "Delay classification: TRACKING_UNAVAILABLE.";
        }
        return "Order " + order.orderReference()
                + " is " + order.status()
                + " with a rider assigned; there is not enough evidence to determine a specific delay reason. "
                + "Delay classification: UNKNOWN.";
    }

    private boolean isDelayQuestion(String message) {
        String normalized = message.toLowerCase(Locale.ROOT);
        return normalized.contains("delay")
                || normalized.contains("late")
                || normalized.contains("slow")
                || normalized.contains("taking long");
    }

    private boolean isMenuQuestion(String message) {
        String normalized = message.toLowerCase(Locale.ROOT);
        return normalized.contains("menu")
                || normalized.contains("price")
                || normalized.contains("available item");
    }

    private boolean isSupportedQuestion(String message) {
        String normalized = message.toLowerCase(Locale.ROOT);
        return normalized.contains("order")
                || normalized.contains("status")
                || normalized.contains("payment")
                || normalized.contains("paid")
                || normalized.contains("deliver")
                || normalized.contains("rider")
                || normalized.contains("eta")
                || normalized.contains("arrival")
                || normalized.contains("menu")
                || normalized.contains("price")
                || normalized.contains("restaurant")
                || normalized.contains("item")
                || isDelayQuestion(message);
    }

    private String orderReference(SupportContext context) {
        return context.orders().stream()
                .findFirst()
                .map(SupportContext.OrderSummary::orderReference)
                .orElse(null);
    }

}
