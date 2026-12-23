package com.calling.agent_server.auth.dto;

import com.calling.agent_server.user.EmailNormalizer;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(

        @NotBlank(message = "Full name is required")
        @Size(max = 150)
        String fullName,

        @NotBlank(message = "Email is required")
        @Email(message = "Invalid email address")
        @Size(max = 254)
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 8, max = 128)
        String password,

        @NotBlank(message = "Phone number is required")
        @Pattern(
                regexp = "^\\+[1-9]\\d{7,14}$",
                message = "Invalid international phone number"
        )
        String phoneNumber,

        @NotBlank(message = "Business name is required")
        @Size(max = 150)
        String businessName,

        @Size(max = 2000)
        String businessUseCase

) {
    public RegisterRequest {
        email = EmailNormalizer.normalize(email);
    }

    @Override // we override so that automatically generated version doesn't include password
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
