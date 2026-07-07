package com.mcesnik.planner_backend.responses;

import com.mcesnik.planner_backend.model.Enums.Interest;
import com.mcesnik.planner_backend.model.Enums.TripStatus;
import com.mcesnik.planner_backend.model.Enums.TripVisibility;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TripResponse {
    private Long id;
    private String name;
    private String description;
    private String destination;
    private Double latitude;
    private Double longitude;
    private LocalDate startDate;
    private LocalDate endDate;
    private TripStatus status;
    private TripVisibility visibility;
    private BigDecimal budget;
    private Set<Interest> interests;
    private String imageUrl;
    private Instant createdAt;
    private Instant updatedAt;
}
