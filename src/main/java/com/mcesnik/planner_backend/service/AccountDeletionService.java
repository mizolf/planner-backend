package com.mcesnik.planner_backend.service;

import com.mcesnik.planner_backend.event.FieldChange;
import com.mcesnik.planner_backend.event.TripEventRecorded;
import com.mcesnik.planner_backend.exception.InvalidPasswordException;
import com.mcesnik.planner_backend.model.Enums.TripEventEntityType;
import com.mcesnik.planner_backend.model.Enums.TripEventType;
import com.mcesnik.planner_backend.model.Enums.TripRole;
import com.mcesnik.planner_backend.model.Trip;
import com.mcesnik.planner_backend.model.User;
import com.mcesnik.planner_backend.model.UserTrip;
import com.mcesnik.planner_backend.repository.UserRepository;
import com.mcesnik.planner_backend.repository.UserTripRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Permanently deletes a user account while keeping shared trip data alive:
 * memberships are removed, owned trips are handed to the longest-standing
 * member (EDITOR before VIEWER) or deleted when the user was the only member.
 * Chat messages, trip events and invites survive via ON DELETE SET NULL
 * (see docs/account-deletion.md).
 */
@Service
public class AccountDeletionService {
    private final UserRepository userRepository;
    private final UserTripRepository userTripRepository;
    private final TripService tripService;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;

    public AccountDeletionService(UserRepository userRepository,
                                  UserTripRepository userTripRepository,
                                  TripService tripService,
                                  PasswordEncoder passwordEncoder,
                                  ApplicationEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.userTripRepository = userTripRepository;
        this.tripService = tripService;
        this.passwordEncoder = passwordEncoder;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public void deleteAccount(User user, String rawPassword) {
        if (!passwordEncoder.matches(rawPassword, user.getPassword())) {
            throw new InvalidPasswordException("Password is incorrect");
        }

        for (UserTrip membership : userTripRepository.findByUserId(user.getId())) {
            if (membership.getRole() == TripRole.OWNER) {
                handleOwnedTrip(membership, user);
            } else {
                leave(membership, user);
            }
        }

        // memberships are already gone, so the cascade on User.userTrips is a no-op
        userRepository.delete(user);
    }

    private void handleOwnedTrip(UserTrip membership, User user) {
        Trip trip = membership.getTrip();
        List<UserTrip> others = userTripRepository.findByTripId(trip.getId()).stream()
                .filter(m -> !m.getUser().getId().equals(user.getId()))
                .toList();

        Optional<UserTrip> successor = oldestWithRole(others, TripRole.EDITOR)
                .or(() -> oldestWithRole(others, TripRole.VIEWER));

        if (successor.isEmpty()) {
            // sole member — delete the whole trip, including its stored image
            tripService.deleteTrip(trip.getId(), user);
            return;
        }

        UserTrip heir = successor.get();
        TripRole oldRole = heir.getRole();
        heir.setRole(TripRole.OWNER);
        userTripRepository.save(heir);

        eventPublisher.publishEvent(new TripEventRecorded(
                trip, user,
                TripEventType.MEMBER_ROLE_CHANGED, TripEventEntityType.MEMBER,
                heir.getUser().getId(), heir.getUser().getFullName(),
                List.of(new FieldChange("role", oldRole.name(), TripRole.OWNER.name()))));

        leave(membership, user);
    }

    private void leave(UserTrip membership, User user) {
        eventPublisher.publishEvent(new TripEventRecorded(
                membership.getTrip(), user,
                TripEventType.MEMBER_LEFT, TripEventEntityType.MEMBER,
                user.getId(), user.getFullName(), null));

        userTripRepository.delete(membership);
    }

    private Optional<UserTrip> oldestWithRole(List<UserTrip> members, TripRole role) {
        return members.stream()
                .filter(m -> m.getRole() == role)
                .min(Comparator.comparing(UserTrip::getJoinedAt)
                        .thenComparing(UserTrip::getId));
    }
}
