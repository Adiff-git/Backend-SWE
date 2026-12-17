package com.example.demo.auth.service.impl;

import com.example.demo.auth.exception.IdentityException;
import com.example.demo.auth.repository.PasswordResetTokenRepository;
import com.example.demo.auth.service.AuthSessionService;
import com.example.demo.user.enums.AccountStatus;
import com.example.demo.user.service.UserService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The writes of password reset, one transaction each. See {@link PasswordResetServiceImpl} for the caller's view. */
@Service @RequiredArgsConstructor
public class PasswordResetTokenService {
    /** A Reset link is valid for 30 minutes. */
    static final Duration LIFETIME = Duration.ofMinutes(30);
    public static final int CLEANUP_BATCH_SIZE = 500;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What the mailer needs to send a link. */
    public record IssuedReset(String email, String token, Instant expiresAt) {}

    private final PasswordResetTokenRepository tokens;
    private final UserService users;
    private final AuthSessionService sessions;
    private final Clock clock;

    /** Replaces the outstanding reset link for an eligible account. */
    @Transactional
    public Optional<IssuedReset> issueFor(String email) {
        Optional<Long> id = users.resolveSecurityIdentifier(email == null || !email.contains("@") ? "" : email);
        if (id.isEmpty()) return Optional.empty();
        var user = users.getUserEntityForUpdate(id.get());
        if (!eligible(user) || !email.equalsIgnoreCase(user.getEmail())) return Optional.empty();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String token = generate();
        Instant expiresAt = now.plus(LIFETIME);
        tokens.upsert(user.getId(), hash(token), expiresAt, now);
        return Optional.of(new IssuedReset(user.getEmail(), token, expiresAt));
    }

    /**
     * Uses the token up and sets the password. The user is locked before the token is consumed (the same order as
     * {@link #issueFor}), and any failure rolls the consumption back, so an unusable account keeps its link unused.
     */
    @Transactional
    public void complete(String token, String newPasswordHash) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String hash = hash(token);
        Long owner = tokens.findUserId(hash, now).orElseThrow(PasswordResetTokenService::invalid);
        var user = users.getUserEntityForUpdate(owner);
        if (!eligible(user) || tokens.consume(hash, clock.instant()).isEmpty()) throw invalid();
        users.replaceEncodedPassword(owner, newPasswordHash);
        sessions.revokeAll(owner, now);
    }

    @Transactional
    public int deleteExpired() {
        return tokens.deleteExpired(clock.instant(), CLEANUP_BATCH_SIZE);
    }

    private static boolean eligible(com.example.demo.user.entity.User user) {
        return user.getAccountStatus() == AccountStatus.ACTIVE && user.getEmail() != null
                && user.getEmailVerifiedAt() != null && user.getPassword() != null;
    }

    private static IdentityException invalid() {
        return new IdentityException(422, "RESET_TOKEN_INVALID", "The reset link is invalid or has expired");
    }

    /** 256 secure random bits, URL-safe, so it can sit in a link as it is. */
    private static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
