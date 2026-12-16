package com.example.demo.config;

import com.example.demo.fixture.review.ReviewFixtures;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.storage.service.ObjectStorageService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

// Cached Spring contexts can outlive every connection in the pool. Keep the migrated database until JVM exit.
@SpringBootTest(properties = "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///review_integration?TC_DAEMON=true")
@ActiveProfiles("test")
public abstract class ReviewIntegrationSupport {
    @Autowired protected EntityManager entities;
    @Autowired protected TransactionTemplate transactions;
    @Autowired protected JdbcTemplate jdbc;
    @MockitoBean protected ObjectStorageService storage;
    protected ReviewFixtures.Purchase purchase;
    @BeforeEach void createReviewFixture() {
        org.mockito.Mockito.when(storage.prepareDownloadSigner(org.mockito.ArgumentMatchers.any()))
                .thenReturn(key -> "https://isolated-review.invalid/" + key);
        purchase = transactions.execute(status -> ReviewFixtures.purchase(entities, OrderStatus.COMPLETED));
    }
    protected java.util.UUID completedImage() {
        return transactions.execute(status -> {
            com.example.demo.media.entity.ImageUpload image = com.example.demo.media.entity.ImageUpload.pending(purchase.owner(), "review/staging/" + java.util.UUID.randomUUID(), "image/png", java.time.Instant.EPOCH, java.time.Instant.EPOCH.plusSeconds(1));
            image.complete("review/final/" + java.util.UUID.randomUUID());
            entities.persist(image); entities.flush(); return image.getId();
        });
    }
    @AfterEach void cleanReviewFixture() {
        // This database belongs to the review suite. The order-payment ledger rejects row deletion.
        jdbc.execute("TRUNCATE TABLE users CASCADE");
    }
}
