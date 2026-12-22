package com.tomato.live.rider;

import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.user.entity.User;
import com.tomato.live.common.enums.Role;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiderDomainTest {

    @Test
    void riderRejectsCapacityAboveLimit() {
        Rider rider = new Rider(
                new User("Rider", "rider@example.com", "hash", Role.RIDER),
                1);

        assertTrue(rider.hasCapacity());
        rider.incrementActiveDeliveries();
        assertFalse(rider.hasCapacity());

        rider.decrementActiveDeliveries();
        assertTrue(rider.hasCapacity());
    }

    @Test
    void availabilityCanBeChanged() {
        Rider rider = new Rider(
                new User("Rider", "rider2@example.com", "hash", Role.RIDER),
                5);

        assertEquals(RiderAvailability.OFFLINE, rider.getAvailability());
        rider.setAvailability(RiderAvailability.ONLINE);
        assertEquals(RiderAvailability.ONLINE, rider.getAvailability());
    }
}
