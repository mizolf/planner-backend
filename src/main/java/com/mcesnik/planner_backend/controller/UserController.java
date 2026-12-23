package com.mcesnik.planner_backend.controller;

import com.mcesnik.planner_backend.DTO.ChangePasswordDTO;
import com.mcesnik.planner_backend.DTO.DeleteAccountDTO;
import com.mcesnik.planner_backend.DTO.UpdateNameDTO;
import com.mcesnik.planner_backend.DTO.UpdatePreferencesDTO;
import com.mcesnik.planner_backend.model.User;
import com.mcesnik.planner_backend.responses.UserResponse;
import com.mcesnik.planner_backend.service.AccountDeletionService;
import com.mcesnik.planner_backend.service.AuthenticationService;
import com.mcesnik.planner_backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RequestMapping("/users")
@RestController
@Validated
public class UserController {
    private final UserService userService;
    private final AccountDeletionService accountDeletionService;
    private final AuthenticationService authenticationService;

    public UserController(UserService userService,
                          AccountDeletionService accountDeletionService,
                          AuthenticationService authenticationService) {
        this.userService = userService;
        this.accountDeletionService = accountDeletionService;
        this.authenticationService = authenticationService;
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> authenticatedUser() {
        return ResponseEntity.ok(UserResponse.from(currentUser()));
    }

    @PutMapping("/me/password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordDTO dto) {
        userService.changePassword(currentUser(), dto);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/name")
    public ResponseEntity<UserResponse> updateName(@Valid @RequestBody UpdateNameDTO dto) {
        return ResponseEntity.ok(userService.updateName(currentUser(), dto.getFullName()));
    }

    @PutMapping("/me/preferences")
    public ResponseEntity<UserResponse> updatePreferences(@Valid @RequestBody UpdatePreferencesDTO dto) {
        return ResponseEntity.ok(userService.updatePreferences(currentUser(), dto.getInterests()));
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteAccount(@Valid @RequestBody DeleteAccountDTO dto,
                                              @RequestHeader("Authorization") String authHeader) {
        accountDeletionService.deleteAccount(currentUser(), dto.getPassword());
        // the account no longer exists — kill the JWT so it can't be replayed
        authenticationService.logout(authHeader.substring(7));
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/onboarding-complete")
    public ResponseEntity<UserResponse> completeOnboarding() {
        return ResponseEntity.ok(userService.markOnboardingComplete(currentUser()));
    }

    @GetMapping("/search")
    public ResponseEntity<UserResponse> searchByEmail(
            @RequestParam @Email(message = "Invalid email format") String email) {
        return userService.findByEmail(email)
                .map(user -> ResponseEntity.ok(UserResponse.builder()
                        .id(user.getId())
                        .fullName(user.getFullName())
                        .email(user.getEmail())
                        .build()))
                .orElse(ResponseEntity.notFound().build());
    }

    private User currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return (User) authentication.getPrincipal();
    }
}
