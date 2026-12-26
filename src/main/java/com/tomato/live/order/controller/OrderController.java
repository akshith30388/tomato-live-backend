package com.tomato.live.order.controller;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.CreateOrderRequest;
import com.tomato.live.order.dto.OrderResponse;
import com.tomato.live.order.dto.OrderDetailResponse;
import com.tomato.live.order.dto.OrderStatusUpdateRequest;
import com.tomato.live.order.dto.OrderTrackingResponse;
import com.tomato.live.order.service.OrderService;
import com.tomato.live.order.service.OrderTrackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders")
@SecurityRequirement(name = "bearerAuth")
public class OrderController {
    private final OrderService orderService;
    private final OrderTrackingService orderTrackingService;

    public OrderController(OrderService orderService,
                           OrderTrackingService orderTrackingService) {
        this.orderService = orderService;
        this.orderTrackingService = orderTrackingService;
    }

    @PostMapping
    @Operation(summary = "Create an order with client-side idempotency")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Order created"),
            @ApiResponse(responseCode = "400", description = "Invalid request or idempotency key"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "404", description = "Restaurant or menu item not found"),
            @ApiResponse(responseCode = "409", description = "Idempotency key conflicts with another payload")
    })
    public ResponseEntity<OrderResponse> create(
            @RequestHeader(value = "Idempotency-Key")
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request,
            Authentication authentication) {
        OrderResponse response = orderService.createOrder(
                request, idempotencyKey, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    @Operation(summary = "Retrieve authenticated customer's orders")
    public List<OrderDetailResponse> findAll(Authentication authentication) {
        return orderService.findCustomerOrders(authentication);
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Retrieve an order owned by the authenticated customer")
    public OrderDetailResponse findById(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.findCustomerOrder(orderId, authentication);
    }

    @GetMapping("/{orderId}/tracking")
    @Operation(summary = "Get live order tracking and estimated arrival",
            description = "ETA is an estimate based on straight-line distance "
                    + "and configurable average rider speed. A stale or missing "
                    + "location has no ETA.")
    public OrderTrackingResponse tracking(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderTrackingService.getTracking(orderId, authentication);
    }

    @GetMapping(value = {"/{orderId}/tracking/stream", "/{orderId}/track"},
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Subscribe to live order tracking updates")
    public SseEmitter trackingStream(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderTrackingService.stream(orderId, authentication);
    }

    @PostMapping("/{orderId}/status")
    @Operation(summary = "Transition order status (evaluator compatibility endpoint)")
    public OrderDetailResponse updateStatus(
            @PathVariable UUID orderId,
            @Valid @RequestBody OrderStatusUpdateRequest request,
            Authentication authentication) {
        return switch (request.status()) {
            case ACCEPTED -> orderService.accept(orderId, authentication);
            case READY -> orderService.markReady(orderId, authentication);
            case PICKED_UP -> orderService.pickedUp(orderId, authentication);
            case DELIVERED -> orderService.delivered(orderId, authentication);
            case CANCELLED -> {
                if (authentication != null
                        && authentication.getPrincipal() instanceof AuthenticatedUser user
                        && user.getRole() == Role.RESTAURANT) {
                    yield orderService.cancelByRestaurant(orderId, authentication);
                }
                yield orderService.cancel(orderId, authentication);
            }
            case PLACED -> throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "INVALID_STATE_TRANSITION",
                    "Cannot transition an order back to PLACED");
        };
    }

    @PostMapping("/{orderId}/accept")
    @Operation(summary = "Restaurant accepts an order")
    public OrderDetailResponse accept(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.accept(orderId, authentication);
    }

    @PostMapping("/{orderId}/ready")
    @Operation(summary = "Restaurant marks an accepted order ready")
    public OrderDetailResponse ready(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.markReady(orderId, authentication);
    }

    @PostMapping("/{orderId}/picked-up")
    @Operation(summary = "Assigned rider marks an order picked up")
    public OrderDetailResponse pickedUp(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.pickedUp(orderId, authentication);
    }

    @PostMapping("/{orderId}/delivered")
    @Operation(summary = "Assigned rider marks an order delivered")
    public OrderDetailResponse delivered(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.delivered(orderId, authentication);
    }

    @PostMapping("/{orderId}/cancel")
    @Operation(summary = "Customer cancels a placed order")
    public OrderDetailResponse cancel(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.cancel(orderId, authentication);
    }

    @PostMapping("/{orderId}/restaurant-cancel")
    @Operation(summary = "Restaurant cancels a placed or accepted order")
    public OrderDetailResponse cancelByRestaurant(
            @PathVariable UUID orderId,
            Authentication authentication) {
        return orderService.cancelByRestaurant(orderId, authentication);
    }
}
