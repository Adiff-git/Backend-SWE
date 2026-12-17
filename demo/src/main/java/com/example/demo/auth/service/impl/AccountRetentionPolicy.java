package com.example.demo.auth.service.impl;

import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AccountRetentionPolicy {
    private final Duration retention;

    public AccountRetentionPolicy(@Value("${security.account.inactive-retention-days:30}") long days) {
        if (days <= 0) throw new IllegalArgumentException("Account retention must be positive");
        retention = Duration.ofDays(days);
    }

    public Instant cutoffAt(Instant now) {
        return now.minus(retention);
    }

    public boolean canRecover(Instant deactivatedAt, Instant now) {
        return deactivatedAt != null && deactivatedAt.isAfter(cutoffAt(now));
    }
}
