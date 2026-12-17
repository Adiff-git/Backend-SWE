package com.example.demo.auth.config;

import com.example.demo.auth.service.impl.InactiveAccountPurgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Daily removal of accounts that stayed deactivated for the retention period. */
@Component @RequiredArgsConstructor
@ConditionalOnProperty(name = "security.account.purge.enabled", havingValue = "true", matchIfMissing = true)
public class InactiveAccountPurgeScheduler {
    private final InactiveAccountPurgeService purge;

    @Scheduled(fixedDelayString = "${security.account.media-cleanup-delay-ms:60000}")
    public void deleteMedia() {
        purge.deleteQueuedMedia();
    }

    @Scheduled(cron = "0 30 2 * * *", zone = "UTC")
    public void run() {
        purge.purgeDue();
    }
}
