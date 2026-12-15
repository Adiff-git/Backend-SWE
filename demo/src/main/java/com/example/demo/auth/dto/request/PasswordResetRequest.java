package com.example.demo.auth.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Ask for a Reset link. */
@Getter @Setter
public class PasswordResetRequest {
    @NotBlank @Email @Size(max = 254) private String email;
}
