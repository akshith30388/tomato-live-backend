package com.tomato.live.order;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.order.entity.Order;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.user.entity.User;
import com.tomato.live.common.enums.Role;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderStateTest {

    @Test
    void recordsLifecycleTransitions() {
        User customer = new User(
                "Customer", "customer@example.com", "hash", Role.CUSTOMER);
        Restaurant restaurant = new Restaurant(
                "Restaurant", "restaurant@example.com", "Address",
                new BigDecimal("17.3850000"),
                new BigDecimal("78.4867000"),
                true);
        Order order = new Order(
                customer, restaurant, new BigDecimal("450.00"),
                "key", "hash");

        assertEquals(OrderStatus.PLACED, order.getStatus());
        order.transitionTo(OrderStatus.ACCEPTED, Instant.now());
        order.transitionTo(OrderStatus.READY, Instant.now());
        order.transitionTo(OrderStatus.PICKED_UP, Instant.now());
        order.transitionTo(OrderStatus.DELIVERED, Instant.now());

        assertEquals(OrderStatus.DELIVERED, order.getStatus());
        assertEquals(BigDecimal.valueOf(450).setScale(2), order.getTotal());
    }
}
