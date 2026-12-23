package com.mcesnik.planner_backend.DTO;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;

@Getter
public class UpdateNameDTO {
    @NotBlank(message = "Full name is required")
    @Size(min = 2, max = 100, message = "Full name must be between 2 and 100 characters")
    private String fullName;

    // Strips here, so that validation sees the name as it will be stored.
    public void setFullName(String fullName) {
        this.fullName = fullName == null ? null : fullName.strip();
    }
}
