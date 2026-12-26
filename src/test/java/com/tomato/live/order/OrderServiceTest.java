package com.tomato.live.order;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.CreateOrderRequest;
import com.tomato.live.order.service.OrderService;
import com.tomato.live.order.repository.OrderItemRepository;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.restaurant.repository.MenuItemRepository;
import com.tomato.live.restaurant.repository.RestaurantRepository;
import com.tomato.live.user.repository.UserRepository;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.order.service.OrderTrackingEventService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class OrderServiceTest {
    @Test
    void rejectsAnOrderWithoutItemsBeforePersistingClientSuppliedTotal() {
        OrderRepository orderRepository = mock(OrderRepository.class);
        RestaurantRepository restaurantRepository =
                mock(RestaurantRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        EntityManager entityManager = mock(EntityManager.class);
        MenuItemRepository menuItemRepository = mock(MenuItemRepository.class);
        OrderItemRepository orderItemRepository =
                mock(OrderItemRepository.class);
        DispatchOutboxRepository outboxRepository =
                mock(DispatchOutboxRepository.class);
        RiderRepository riderRepository = mock(RiderRepository.class);
        OrderTrackingEventService trackingEventService =
                mock(OrderTrackingEventService.class);
        OrderService service = new OrderService(
                orderRepository, restaurantRepository, userRepository,
                entityManager, menuItemRepository, orderItemRepository,
                outboxRepository, riderRepository, trackingEventService);
        AuthenticatedUser customer = new AuthenticatedUser(
                UUID.randomUUID(), "customer@example.com", Role.CUSTOMER);
        var authentication = new UsernamePasswordAuthenticationToken(
                customer, null, customer.getAuthorities());
        CreateOrderRequest request = new CreateOrderRequest(
                UUID.randomUUID(), new BigDecimal("100.00"),
                null, null, List.of());

        assertThrows(BusinessException.class,
                () -> service.createOrder(request, "request-key", authentication));
        verifyNoInteractions(restaurantRepository, userRepository, entityManager,
                menuItemRepository, orderItemRepository, outboxRepository,
                riderRepository, trackingEventService);
    }
}
