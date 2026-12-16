package com.example.demo.auth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Set a new password with the token of a Reset link. The password rules are checked by the password policy. */
@Getter @Setter
public class ResetPasswordRequest {
    @NotBlank @Size(max = 200) private String token;
    @NotBlank @Size(max = 200) private String newPassword;
}
