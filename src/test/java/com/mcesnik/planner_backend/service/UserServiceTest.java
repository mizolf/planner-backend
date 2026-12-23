package com.mcesnik.planner_backend.service;

import com.mcesnik.planner_backend.exception.ResourceNotFoundException;
import com.mcesnik.planner_backend.model.Enums.Interest;
import com.mcesnik.planner_backend.model.User;
import com.mcesnik.planner_backend.repository.UserRepository;
import com.mcesnik.planner_backend.responses.UserResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @InjectMocks
    private UserService service;

    @Test
    void updateNameChangesOnlyTheNameOfTheStoredUser() {
        User stale = user();
        User stored = user();
        stored.setPreferredInterests(new HashSet<>(Set.of(Interest.FOOD)));
        when(userRepository.findById(1L)).thenReturn(Optional.of(stored));

        UserResponse response = service.updateName(stale, "Ana Kovač");

        assertEquals("Ana Kovač", stored.getFullName());
        assertEquals("Ana Kovač", response.getFullName());
        assertEquals(Set.of(Interest.FOOD), response.getPreferredInterests());
        verify(userRepository, never()).save(stale);
    }

    @Test
    void updateNameFailsWhenTheUserNoLongerExists() {
        when(userRepository.findById(1L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.updateName(user(), "Ana Kovač"));
    }

    private static User user() {
        User user = new User("Ana Horvat", "ana@example.com", "hash");
        user.setId(1L);
        return user;
    }
}
