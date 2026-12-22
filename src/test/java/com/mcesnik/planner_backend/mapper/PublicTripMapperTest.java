package com.mcesnik.planner_backend.mapper;

import com.mcesnik.planner_backend.model.Trip;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PublicTripMapperTest {

    private final PublicTripMapper mapper = new PublicTripMapper();

    @Test
    void showsThePlannedBudget() {
        Trip trip = Trip.builder().budget(new BigDecimal("900.00")).build();

        assertEquals(new BigDecimal("900.00"), mapper.toSummary(trip, "Lucija P.", 4).getBudget());
        assertEquals(new BigDecimal("900.00"), mapper.toDetail(trip, List.of(), "Lucija P.", 4).getBudget());
    }

    @Test
    void leavesTheBudgetEmptyWhenTheOwnerHasNotSetOne() {
        Trip trip = Trip.builder().build();

        assertNull(mapper.toSummary(trip, "Lucija P.", 4).getBudget());
        assertNull(mapper.toDetail(trip, List.of(), "Lucija P.", 4).getBudget());
    }
}
