package com.example.demo.auth.controller;

import com.example.demo.auth.dto.request.InitialPasswordRequest;
import com.example.demo.auth.service.InitialPasswordService;
import com.example.demo.common.identity.CurrentUserIdProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController @RequiredArgsConstructor
@ConditionalOnProperty(name="security.verification.enabled",havingValue="true")
public class InitialPasswordController {
    private final InitialPasswordService passwords;
    private final CurrentUserIdProvider identity;

    @PostMapping("/api/me/password/setup-link")
    public ResponseEntity<Void> requestLink(@AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        passwords.requestLink(identity.getCurrentUserId(), UUID.fromString(jwt.getClaimAsString("sid")), request.getRemoteAddr());
        return ResponseEntity.accepted().header("Cache-Control", "no-store").build();
    }

    @PostMapping(value="/api/auth/initial-password",consumes="application/json")
    public ResponseEntity<Void> set(@Valid @RequestBody InitialPasswordRequest body, HttpServletRequest request) {
        passwords.set(body.getNewPassword(), body.getToken(), request.getRemoteAddr());
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }
}
