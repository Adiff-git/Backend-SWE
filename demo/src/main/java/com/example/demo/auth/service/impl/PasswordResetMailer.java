package com.example.demo.auth.service.impl;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends the Reset link email on its own thread, so the response time does not show whether the address is registered.
 * A failed send is logged without the address or the link, and the user simply asks again.
 */
@Component
public class PasswordResetMailer {
    private static final Logger LOG = LoggerFactory.getLogger(PasswordResetMailer.class);
    private final ObjectProvider<JavaMailSender> senders;
    private final Clock clock;
    private final String from;
    private final String frontendBaseUrl;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public PasswordResetMailer(ObjectProvider<JavaMailSender> senders, Clock clock,
            @Value("${security.password-reset.mail-from:${security.verification.mail-from:no-reply@localhost.localdomain}}") String from,
            @Value("${security.password-reset.frontend-base-url:${catalog.sharing.frontend-base-url:http://localhost:5173}}") String frontendBaseUrl) {
        this.senders = senders;
        this.clock = clock;
        this.from = from == null || from.isBlank() ? "no-reply@localhost.localdomain" : from;
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/") ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1) : frontendBaseUrl;
    }

    /** {@code <frontend base URL>/reset-password?token=…}. The token is URL-safe base64, so it needs no escaping. */
    String linkFor(String token) {
        return frontendBaseUrl + "/reset-password?token=" + token;
    }

    public void send(PasswordResetTokenService.IssuedReset reset) {
        sendLink(reset.email(), reset.expiresAt(), "Reset your password",
                "Use this link to choose a new password:", linkFor(reset.token()));
    }

    void sendInitialPasswordLink(String email, String token, Instant expiresAt) {
        sendLink(email, expiresAt, "Create your password", "Use this link to create your first password:",
                frontendBaseUrl + "/set-initial-password#token=" + token);
    }

    private void sendLink(String email, Instant expiresAt, String subject, String instruction, String link) {
        executor.execute(() -> {
            try {
                JavaMailSender sender = senders.getIfAvailable();
                if (sender == null) throw new IllegalStateException("Mail unavailable");
                long minutes = Math.max(1, Duration.between(clock.instant(), expiresAt).toMinutes());
                SimpleMailMessage message = new SimpleMailMessage();
                message.setFrom(from);
                message.setTo(email);
                message.setSubject(subject);
                message.setText(instruction + "\n" + link
                        + "\n\nThe link expires in " + minutes + " minutes and works once. If you did not ask for it, ignore this email.");
                sender.send(message);
            } catch (RuntimeException failure) {
                LOG.warn("Password link email could not be sent");
            }
        });
    }
}
