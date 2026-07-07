package com.mcesnik.planner_backend.DTO;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DeleteAccountDTO {
    @NotBlank(message = "Password is required")
    private String password;
}
