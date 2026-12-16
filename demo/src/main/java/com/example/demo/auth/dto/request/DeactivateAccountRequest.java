package com.example.demo.auth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Deactivate the signed-in account. The current password confirms it. */
@Getter @Setter
public class DeactivateAccountRequest {
    @NotBlank @Size(max = 200) private String currentPassword;
}
