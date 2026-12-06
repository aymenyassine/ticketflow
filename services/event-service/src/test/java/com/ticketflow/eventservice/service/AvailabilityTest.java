package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.Availability;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AvailabilityTest {

    @Test void mapsRemainingQuantityToCoarseIndicators() {
        assertEquals(Availability.SOLD_OUT, Availability.of(0, 10));
        assertEquals(Availability.SOLD_OUT, Availability.of(-1, 10));
        assertEquals(Availability.LIMITED, Availability.of(1, 10));
        assertEquals(Availability.LIMITED, Availability.of(10, 10));
        assertEquals(Availability.AVAILABLE, Availability.of(11, 10));
        assertEquals(Availability.AVAILABLE, Availability.of(500, 10));
    }

    @Test void overallAvailabilityKeepsTheBestOpenTier() {
        assertEquals(Availability.AVAILABLE,
                Availability.best(List.of(Availability.SOLD_OUT, Availability.AVAILABLE)));
        assertEquals(Availability.LIMITED,
                Availability.best(List.of(Availability.SOLD_OUT, Availability.LIMITED)));
        assertEquals(Availability.SOLD_OUT,
                Availability.best(List.of(Availability.SOLD_OUT, Availability.SOLD_OUT)));
        // single-price events have no tier stock
        assertEquals(Availability.AVAILABLE, Availability.best(List.of()));
    }
}
