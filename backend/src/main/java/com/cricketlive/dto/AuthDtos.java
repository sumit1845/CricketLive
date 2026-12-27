package com.cricketlive.dto;

import com.cricketlive.model.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class AuthDtos {

    public record SignupRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Valid email is required")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 6, max = 100, message = "Password must be at least 6 characters")
        String password,

        @NotBlank(message = "Name is required")
        @Size(min = 2, max = 80, message = "Name must be between 2 and 80 characters")
        String name
    ) {}

    public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Valid email is required")
        String email,

        @NotBlank(message = "Password is required")
        String password
    ) {}

    public record UserView(Long id, String email, String name, String role) {
        public static UserView from(User user) {
            return new UserView(user.getId(), user.getEmail(), user.getName(), user.getRole().name().toLowerCase());
        }
    }

    public record AuthResponse(String token, UserView user) {}
}
