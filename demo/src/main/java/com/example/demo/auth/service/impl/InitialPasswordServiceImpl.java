package com.example.demo.auth.service.impl;

import com.example.demo.auth.exception.AuthenticationFailedException;
import com.example.demo.auth.exception.IdentityException;
import com.example.demo.auth.service.AuthSessionService;
import com.example.demo.auth.service.IdentityCommandOutcome;
import com.example.demo.auth.service.IdentityCommandService;
import com.example.demo.auth.service.IdentityEntryBoundary;
import com.example.demo.auth.service.IdentityProofService;
import com.example.demo.auth.service.InitialPasswordService;
import com.example.demo.auth.validator.PasswordPolicyValidator;
import com.example.demo.user.entity.User;
import com.example.demo.user.enums.AccountStatus;
import com.example.demo.user.exception.ResourceNotFoundException;
import com.example.demo.user.service.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Service @RequiredArgsConstructor
@ConditionalOnProperty(name = "security.verification.enabled", havingValue = "true")
public class InitialPasswordServiceImpl implements InitialPasswordService {
    private static final Duration LINK_LIFETIME = Duration.ofMinutes(5);
    private static final String LINK_CONTEXT = "initial-password-link:v1";

    private final UserService users;
    private final AuthSessionService sessions;
    private final IdentityCommandService commands;
    private final IdentityProofService proofs;
    private final PasswordResetRateLimiter limits;
    private final PasswordResetMailer mailer;
    private final PasswordPolicyValidator policy;
    private final PasswordEncoder passwords;
    private final JsonMapper json;
    private final Clock clock;

    private record EmailLink(Long owner, UUID sessionId, String email, Instant verifiedAt, Instant expiresAt) {}

    @Override
    public void requestLink(Long owner, UUID sid, String clientIp) {
        IdentityEntryBoundary.require();
        limits.checkInitialPasswordRequest(clientIp, owner);
        EmailLink link = commands.execute(() -> {
            User user = eligibleLockedUser(owner, sid);
            return IdentityCommandOutcome.accepted(new EmailLink(owner, sid, user.getEmail(),
                    user.getEmailVerifiedAt(), clock.instant().plus(LINK_LIFETIME)));
        }).getValue();
        byte[] protectedLink = proofs.encrypt(json.writeValueAsBytes(link), LINK_CONTEXT);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(protectedLink);
        mailer.sendInitialPasswordLink(link.email(), token, link.expiresAt());
    }

    @Override
    public void set(String password, String token, String clientIp) {
        IdentityEntryBoundary.require();
        limits.checkInitialPasswordSubmit(clientIp);
        policy.validate(password);
        EmailLink link = readLink(token);
        if (!clock.instant().isBefore(link.expiresAt())) throw invalidLink();
        String encodedPassword = passwords.encode(password);
        commands.execute(() -> {
            User user;
            try {
                user = eligibleLockedUser(link.owner(), link.sessionId());
            } catch (ResourceNotFoundException | AuthenticationFailedException | IdentityException rejected) {
                throw invalidLink();
            }
            Instant now = clock.instant();
            if (!now.isBefore(link.expiresAt())
                    || !Objects.equals(link.email(), user.getEmail())
                    || !Objects.equals(link.verifiedAt(), user.getEmailVerifiedAt())
                    || !users.getUserSecuritySnapshot(link.owner()).getAuthorities().contains("MANAGE_USER_PROFILE")) {
                throw invalidLink();
            }
            // The locked, passwordless account is the single-use gate for every outstanding link.
            users.setInitialEncodedPassword(link.owner(), encodedPassword);
            sessions.revokeAll(link.owner(), now);
            return IdentityCommandOutcome.accepted(null);
        });
    }

    private User eligibleLockedUser(Long owner, UUID sid) {
        User user = users.getUserEntityForUpdate(owner);
        var session = sessions.getSessionEntityForUpdate(sid);
        if (user.getAccountStatus() != AccountStatus.ACTIVE
                || !owner.equals(session.getUserId()) || !session.isActiveAt(clock.instant())) {
            throw new IdentityException(401, "AUTHENTICATION_FAILED", "Authentication failed");
        }
        if (user.getPassword() != null) {
            throw new IdentityException(409, "PASSWORD_ALREADY_SET", "A local password is already set");
        }
        if (user.getEmail() == null || user.getEmailVerifiedAt() == null) {
            throw new IdentityException(409, "VERIFIED_EMAIL_REQUIRED", "A verified email address is required");
        }
        return user;
    }

    private EmailLink readLink(String token) {
        try {
            byte[] encrypted = Base64.getUrlDecoder().decode(token);
            EmailLink link = json.readValue(proofs.decrypt(encrypted, LINK_CONTEXT), EmailLink.class);
            if (link == null || link.owner() == null || link.sessionId() == null || link.expiresAt() == null) throw invalidLink();
            return link;
        } catch (IllegalArgumentException | JacksonException rejected) {
            throw invalidLink();
        }
    }

    private static IdentityException invalidLink() {
        return new IdentityException(422, "INITIAL_PASSWORD_LINK_INVALID", "The password setup link is invalid or has expired");
    }
}
