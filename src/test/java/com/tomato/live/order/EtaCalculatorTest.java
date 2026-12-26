package com.tomato.live.order;

import com.tomato.live.order.service.EtaCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EtaCalculatorTest {
    @Test
    void calculatesHaversineDistanceAndSpeedBasedEta() {
        EtaCalculator calculator = new EtaCalculator(20);
        double distance = calculator.distanceKm(
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ONE);

        assertEquals(111.195, distance, 0.01);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        assertEquals(start.plusSeconds(20016), calculator.estimateArrival(
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ONE,
                start));
    }

    @Test
    void rejectsInvalidAverageSpeed() {
        assertThrows(IllegalArgumentException.class,
                () -> new EtaCalculator(0));
    }
}
