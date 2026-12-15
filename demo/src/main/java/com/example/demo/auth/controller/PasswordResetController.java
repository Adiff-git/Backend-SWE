package com.example.demo.auth.controller;

import com.example.demo.auth.dto.request.PasswordResetRequest;
import com.example.demo.auth.dto.request.ResetPasswordRequest;
import com.example.demo.auth.service.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Password reset for a signed-out user: ask for a Reset link by email, then set a new password with it. */
@RestController @RequestMapping("/api/auth/password-reset") @RequiredArgsConstructor
public class PasswordResetController {
    private final PasswordResetService resets;

    /** Always 202 with no body, so it does not tell whether the email is registered. */
    @PostMapping(value = "/request", consumes = "application/json")
    public ResponseEntity<Void> request(@Valid @RequestBody PasswordResetRequest body, HttpServletRequest http) {
        resets.request(body.getEmail(), http.getRemoteAddr());
        return ResponseEntity.accepted().header("Cache-Control", "no-store").build();
    }

    /** Sets the password and signs every session out. No tokens are issued: the user signs in themself. */
    @PostMapping(consumes = "application/json")
    public ResponseEntity<Void> reset(@Valid @RequestBody ResetPasswordRequest body, HttpServletRequest http) {
        resets.reset(body.getToken(), body.getNewPassword(), http.getRemoteAddr());
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }
}
