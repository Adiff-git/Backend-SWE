package com.example.demo.auth.service.impl;

import com.example.demo.auth.service.PasswordResetService;
import com.example.demo.auth.validator.PasswordPolicyValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Password reset as the caller sees it. Deliberately not transactional: hashing is slow and must not hold a
 * connection, and the email goes out only after the token transaction has committed.
 */
@Service @RequiredArgsConstructor
public class PasswordResetServiceImpl implements PasswordResetService {
    private final PasswordResetRateLimiter limits;
    private final PasswordResetTokenService tokens;
    private final PasswordResetMailer mailer;
    private final PasswordPolicyValidator policy;
    private final PasswordEncoder encoder;

    public void request(String email, String clientIp) {
        String normalized = email == null ? "" : email.strip().toLowerCase(java.util.Locale.ROOT);
        limits.checkRequest(clientIp, normalized);
        tokens.issueFor(normalized).ifPresent(mailer::send);
    }

    public void reset(String token, String newPassword, String clientIp) {
        limits.checkSubmit(clientIp);
        // Checked first so a weak password does not use the link up.
        policy.validate(newPassword);
        tokens.complete(token, encoder.encode(newPassword));
    }
}
