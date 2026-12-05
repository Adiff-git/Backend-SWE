package com.example.demo.sharing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.demo.catalog.exception.CatalogStorageUnavailableException;
import com.example.demo.catalog.storage.ProductImageStorage;
import com.example.demo.user.service.UserService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///product_sharing",
        "spring.datasource.hikari.maximum-pool-size=8",
        "catalog.sharing.frontend-base-url=https://shop.example.test/app/",
        "catalog.sharing.public-base-url=https://links.example.test/",
        "catalog.sharing.default-image-url=https://media.example.test/backup.png",
        "catalog.sharing.share-requests-per-minute=24",
        "catalog.sharing.resolutions-per-minute=32"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProductSharingHttpIT {
    private static final AtomicInteger PEERS = new AtomicInteger();
    private static final String SHORT_BASE = "https://links.example.test/s/";
    private static final String PRODUCT_BASE = "https://shop.example.test/app/products/";
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(10);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    @Autowired ProductShareService service;
    @LocalServerPort int port;
    @MockitoBean ShortCodeGenerator codes;
    @MockitoSpyBean ProductImageStorage imageStorage;

    private UUID category;
    private String peer;

    @BeforeEach
    void prepare() {
        category = UUID.randomUUID();
        peer = "198.51.100." + PEERS.incrementAndGet();
        jdbc.update("INSERT INTO categories(id,name) VALUES (?,?)", category, "Sharing " + category);
        var randomness = new ShortCodeGenerator();
        when(codes.next()).thenAnswer(call -> randomness.next());
    }

    @Test
    void guestAndCustomerReuseLazyLinkForOutOfStockProductWithoutBehaviorEvents() throws Exception {
        UUID product = published("Máy tính", "Mô tả");
        UUID other = published("Điện thoại", null);
        assertThat(countLinks(product)).isZero();
        perform(get("/api/products/{id}", product)).andExpect(status().isOk())
                .andExpect(jsonPath("$.variants[0].availability.availableQuantity").value(0));
        assertThat(countLinks(product)).isZero();

        String code = createLink(product);
        String username = "share-" + UUID.randomUUID();
        users.createVerifiedAccount(username + "@example.test", passwords.encode("Password 123"), Instant.now());
        String token = perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("identifier", username, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
        assertThat(token).startsWith("Bearer ");
        perform(post("/api/products/{id}/share-link", product).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.shortUrl").value(SHORT_BASE + code));
        assertThat(createLink(other)).isNotEqualTo(code);
        assertThat(count(product, "share_request_count")).isEqualTo(2);
        assertThat(count(product, "link_visit_count")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_behavior_events WHERE product_id=?", Long.class, product))
                .isZero();
    }

    @Test
    void lifecycleAndMetadataStayCurrentAndUnavailableResponsesAreGeneric() throws Exception {
        UUID product = published("Máy tính \"<script>", "Mô tả & thông tin <b>riêng</b>");
        String code = createLink(product);
        perform(get("/s/{code}", code))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(content().string(containsString("Máy tính &quot;&lt;script&gt;")))
                .andExpect(content().string(containsString("Mô tả &amp; thông tin &lt;b&gt;riêng&lt;/b&gt;")))
                .andExpect(content().string(containsString("property=\"og:image\" content=\"http://127.0.0.1:1/")))
                .andExpect(content().string(containsString("primary.webp")))
                .andExpect(content().string(containsString("property=\"og:site_name\" content=\"Chạm Tech\"")))
                .andExpect(content().string(containsString("property=\"og:type\" content=\"website\"")))
                .andExpect(content().string(containsString("property=\"og:url\" content=\"" + SHORT_BASE + code)))
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + SHORT_BASE + code)))
                .andExpect(content().string(containsString("href=\"" + PRODUCT_BASE + product)))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(not(containsString("og:price"))))
                .andExpect(content().string(not(containsString("inventory"))));

        jdbc.update("UPDATE products SET name='Tên mới',description=NULL WHERE id=?", product);
        jdbc.update("UPDATE product_images SET object_key=? WHERE product_id=?", product + "/updated.webp", product);
        perform(get("/s/{code}", code)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tên mới")))
                .andExpect(content().string(containsString("updated.webp")))
                .andExpect(content().string(containsString("Xem thông tin sản phẩm tại Chạm Tech.")));

        jdbc.update("UPDATE products SET status='UNPUBLISHED' WHERE id=?", product);
        String error = unavailable(code);
        assertThat(error).isEqualTo(unavailable("invalid")).isEqualTo(unavailable("00000000"))
                .doesNotContain("Tên mới", "og:title", "updated.webp", product.toString());
        perform(post("/api/products/{id}/share-link", product)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Product not found"));
        assertThat(count(product, "link_visit_count")).isEqualTo(2);
        assertThat(count(product, "share_request_count")).isEqualTo(1);

        jdbc.update("UPDATE products SET status='ARCHIVED' WHERE id=?", product);
        assertThat(unavailable(code)).isEqualTo(error);
        jdbc.update("UPDATE products SET status='PUBLISHED' WHERE id=?", product);
        assertThat(createLink(product)).isEqualTo(code);
        perform(get("/s/{code}", code)).andExpect(status().isOk());
        assertThat(count(product, "link_visit_count")).isEqualTo(3);
        assertThat(count(product, "share_request_count")).isEqualTo(2);
    }

    @Test
    void missingOrUnavailableImageUsesConfiguredSafeFallback() throws Exception {
        UUID product = published("Máy", null);
        String code = createLink(product);
        doThrow(new CatalogStorageUnavailableException()).when(imageStorage).prepareReadSigner();
        perform(get("/s/{code}", code)).andExpect(status().isOk())
                .andExpect(content().string(containsString("property=\"og:image\" content=\"https://media.example.test/backup.png\"")));
        assertThat(count(product, "link_visit_count")).isEqualTo(1);
    }

    @Test
    void rejectsInvalidInputAndUnrelatedProtectedRoutesAndIgnoresUntrustedHeaders() throws Exception {
        UUID product = published("Public", null);
        UUID draft = insertProduct(UUID.randomUUID(), "Draft", null, "DRAFT");
        perform(post("/api/products/nope/share-link")).andExpect(status().isBadRequest());
        for (UUID missing : List.of(draft, UUID.randomUUID())) {
            perform(post("/api/products/{id}/share-link", missing)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Product not found"));
            assertThat(countLinks(missing)).isZero();
        }
        perform(post("/api/products/{id}/share-link", product).queryParam("url", "//attacker.test"))
                .andExpect(status().isBadRequest());
        perform(post("/api/products/{id}/share-link", product).contentType("application/json")
                .content("{\"url\":\"https://attacker.test\"}")).andExpect(status().isBadRequest());
        perform(post("/api/products/{id}/share-link", product).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        perform(get("/api/admin/catalog/products")).andExpect(status().isUnauthorized());
        perform(get("/api/me/cart")).andExpect(status().isUnauthorized());
        perform(post("/s/abcdefgh")).andExpect(status().isForbidden());
        perform(options("/api/products/{id}/share-link", product).header("Origin", "https://shop.example.test")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization")).andExpect(status().isOk());
        assertThat(countLinks(product)).isZero();

        String body = perform(post("/api/products/{id}/share-link", product).header("Host", "attacker.test")
                .header("X-Forwarded-Host", "attacker.test").header("X-Forwarded-Proto", "http")
                .header("Forwarded", "host=attacker.test;proto=http")).andExpect(status().isOk())
                .andExpect(jsonPath("$.originalUrl").value(PRODUCT_BASE + product))
                .andReturn().getResponse().getContentAsString();
        String code = extractCode(body);
        perform(get("/s/{code}", code).queryParam("next", "https://attacker.test")
                .header("Host", "attacker.test").header("X-Forwarded-Host", "attacker.test"))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(not(containsString("attacker.test"))));
    }

    @Test
    void realHttpPostAndHeadUseTheDocumentedContract() throws Exception {
        UUID product = published("Máy", null);
        String backend = "http://localhost:" + port;
        try (var client = HttpClient.newHttpClient()) {
            var share = client.send(HttpRequest.newBuilder(URI.create(backend + "/api/products/" + product + "/share-link"))
                    .timeout(HTTP_TIMEOUT).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(share.statusCode()).isEqualTo(200);
            String code = extractCode(share.body());
            assertThat(count(product, "share_request_count")).isEqualTo(1);
            var uri = URI.create(backend + "/s/" + code);
            var head = client.send(HttpRequest.newBuilder(uri).timeout(HTTP_TIMEOUT)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(head.statusCode()).isEqualTo(200);
            assertThat(head.headers().firstValue("Content-Type")).contains("text/html;charset=UTF-8");
            assertThat(head.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(head.body()).isEmpty();
            assertThat(count(product, "link_visit_count")).isZero();
            var get = client.send(HttpRequest.newBuilder(uri).timeout(HTTP_TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(get.statusCode()).isEqualTo(200);
            assertThat(get.body()).contains("Máy");
            assertThat(count(product, "link_visit_count")).isEqualTo(1);
        }
    }

    @Test
    void rateLimitsBeforeDbWorkAndIgnoresSpoofedClientAddresses() throws Exception {
        UUID product = published("Rate", null);
        String code = createLink(product);
        for (int i = 1; i < 24; i++) {
            perform(post("/api/products/invalid/share-link")).andExpect(status().isBadRequest());
        }
        perform(post("/api/products/{id}/share-link", product).header("X-Forwarded-For", "203.0.113.21")
                .header("Origin", "https://shop.example.test"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(header().string("Access-Control-Expose-Headers", containsString("Retry-After")))
                .andExpect(jsonPath("$.status").value(429));
        for (int i = 0; i < 32; i++) {
            perform(get("/s/invalid")).andExpect(status().isNotFound());
        }
        perform(get("/s/{code}", code)).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        assertThat(count(product, "share_request_count")).isEqualTo(1);
        assertThat(count(product, "link_visit_count")).isZero();
    }

    @Test
    void concurrentFirstShareAndVisitsCommitEveryAcceptedIncrement() throws Exception {
        UUID product = published("Parallel", null);
        List<String> codes = concurrent(12, () -> createLink(product));
        assertThat(codes).containsOnly(codes.getFirst());
        assertThat(countLinks(product)).isEqualTo(1);
        assertThat(count(product, "share_request_count")).isEqualTo(12);
        concurrent(12, () -> perform(get("/s/{code}", codes.getFirst())).andExpect(status().isOk()));
        assertThat(count(product, "link_visit_count")).isEqualTo(12);
    }

    @Test
    void twoConcurrentProductsRetryARealUniqueCodeCollisionAndKeepCaseSensitiveCodes() throws Exception {
        UUID first = published("First", null);
        UUID second = published("Second", null);
        var generation = new AtomicInteger();
        var barrier = new CyclicBarrier(2);
        when(codes.next()).thenAnswer(call -> {
            if (generation.incrementAndGet() <= 2) {
                barrier.await(10, TimeUnit.SECONDS);
                return "aB3xK9pL";
            }
            return "AB3xK9pL";
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> createLink(first));
            var b = pool.submit(() -> createLink(second));
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("aB3xK9pL", "AB3xK9pL");
        }
        verify(codes, times(3)).next();
        for (UUID product : List.of(first, second)) {
            String assigned = jdbc.queryForObject("SELECT short_code FROM product_share_links WHERE product_id=?",
                    String.class, product);
            perform(get("/s/{code}", assigned)).andExpect(status().isOk())
                    .andExpect(content().string(containsString(PRODUCT_BASE + product)));
            assertThat(count(product, "share_request_count")).isEqualTo(1);
            assertThat(count(product, "link_visit_count")).isEqualTo(1);
        }
    }

    @Test
    void exhaustionAndRollbackLeaveExistingAssociationsAndCountersIntact() throws Exception {
        UUID first = published("First", null);
        UUID second = published("Second", null);
        when(codes.next()).thenReturn("repeat01");
        assertThat(createLink(first)).isEqualTo("repeat01");
        perform(post("/api/products/{id}/share-link", second)).andExpect(status().isServiceUnavailable());
        verify(codes, times(1 + ProductShareService.MAX_CODE_ATTEMPTS)).next();
        assertThat(count(first, "share_request_count")).isEqualTo(1);
        assertThat(countLinks(second)).isZero();
        when(codes.next()).thenReturn("second01");
        tx.executeWithoutResult(status -> {
            service.getOrCreate(first);
            service.getOrCreate(second);
            status.setRollbackOnly();
        });
        assertThat(count(first, "share_request_count")).isEqualTo(1);
        assertThat(countLinks(second)).isZero();
        assertThat(createLink(second)).isEqualTo("second01");
        jdbc.update("UPDATE product_share_links SET link_visit_count=? WHERE product_id=?", Long.MAX_VALUE, second);
        perform(get("/s/second01")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("org.postgresql"))));
        assertThat(count(second, "link_visit_count")).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void deletionAndUuidReuseWhileResolutionIsInFlightCannotReviveOldLink() throws Exception {
        UUID product = published("Original", null);
        String code = createLink(product);
        var preparing = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        doAnswer(call -> {
            preparing.countDown();
            if (!proceed.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for replacement Product");
            }
            return call.callRealMethod();
        }).when(imageStorage).prepareReadSigner();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var oldRequest = pool.submit(() -> unavailable(code));
            try {
                assertThat(preparing.await(10, TimeUnit.SECONDS)).isTrue();
                tx.executeWithoutResult(transaction -> deleteCatalogFixture(product));
                perform(post("/api/products/{id}/share-link", product)).andExpect(status().isNotFound());
                publish(product, "Replacement", null);
                assertThat(createLink(product)).isNotEqualTo(code);
            } finally {
                proceed.countDown();
            }
            assertThat(oldRequest.get(15, TimeUnit.SECONDS)).doesNotContain("Original", "Replacement");
        }
        assertThat(jdbc.queryForMap("SELECT product_id,link_visit_count FROM product_share_links WHERE short_code=?", code))
                .containsEntry("product_id", null).containsEntry("link_visit_count", 0L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shareWaitsForInFlightVisibilityChangeOrDeletion(boolean delete) throws Exception {
        UUID product = published("Hiding", null);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var response = tx.execute(transaction -> {
                if (delete) {
                    deleteCatalogFixture(product);
                } else {
                    jdbc.update("UPDATE products SET status='UNPUBLISHED' WHERE id=?", product);
                }
                var pending = pool.submit(() -> perform(post("/api/products/{id}/share-link", product))
                        .andExpect(status().isNotFound()));
                waitForProductReader();
                return pending;
            });
            response.get(15, TimeUnit.SECONDS);
        }
        assertThat(countLinks(product)).isZero();
    }

    private void deleteCatalogFixture(UUID product) {
        jdbc.update("DELETE FROM product_images WHERE product_id=?", product);
        jdbc.update("DELETE FROM product_variants WHERE product_id=?", product);
        jdbc.update("DELETE FROM products WHERE id=?", product);
    }

    private void waitForProductReader() {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < until) {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM pg_stat_activity
                    WHERE wait_event_type='Lock' AND query LIKE '%FOR SHARE OF p%')
                    """, Boolean.class))) {
                return;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new AssertionError("Share request did not wait on Product lock");
    }

    private <T> List<T> concurrent(int requests, Callable<T> operation) throws Exception {
        var start = new CyclicBarrier(requests);
        try (var pool = Executors.newFixedThreadPool(requests)) {
            var futures = new ArrayList<java.util.concurrent.Future<T>>();
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return operation.call();
                }));
            }
            var result = new ArrayList<T>();
            for (var future : futures) {
                result.add(future.get(20, TimeUnit.SECONDS));
            }
            return result;
        }
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(servletRequest -> {
            servletRequest.setRemoteAddr(peer);
            return servletRequest;
        }));
    }

    private String createLink(UUID product) throws Exception {
        String body = perform(post("/api/products/{id}/share-link", product))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.productId").value(product.toString()))
                .andExpect(jsonPath("$.originalUrl").value(PRODUCT_BASE + product))
                .andReturn().getResponse().getContentAsString();
        return extractCode(body);
    }

    private String extractCode(String body) {
        String url = json.readTree(body).get("shortUrl").asText();
        assertThat(url).startsWith(SHORT_BASE);
        String code = url.substring(SHORT_BASE.length());
        assertThat(code).matches("[0-9A-Za-z]{8}");
        return code;
    }

    private String unavailable(String code) throws Exception {
        return perform(get("/s/{code}", code)).andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(containsString("Sản phẩm không khả dụng")))
                .andReturn().getResponse().getContentAsString();
    }

    private UUID published(String name, String description) {
        UUID product = UUID.randomUUID();
        publish(product, name, description);
        return product;
    }

    private void publish(UUID product, String name, String description) {
        tx.executeWithoutResult(status -> {
            insertProduct(product, name, description, "PUBLISHED");
            jdbc.update("""
                    INSERT INTO product_variants(id,product_id,sku,option_combination,base_price)
                    VALUES (?,?,?,'{}',12500)
                    """, UUID.randomUUID(), product, "SHARE-" + product);
            jdbc.update("""
                    INSERT INTO product_images(id,product_id,object_key,alt_text,content_type,byte_size,width,height,display_order,is_primary,created_at)
                    VALUES (?,?,?,'Image','image/webp',100,800,600,0,true,CURRENT_TIMESTAMP)
                    """, UUID.randomUUID(), product, product + "/primary.webp");
        });
    }

    private UUID insertProduct(UUID id, String name, String description, String status) {
        jdbc.update("INSERT INTO products(id,category_id,name,description,status) VALUES (?,?,?,?,?)",
                id, category, name, description, status);
        return id;
    }

    private long countLinks(UUID product) {
        return jdbc.queryForObject("SELECT count(*) FROM product_share_links WHERE product_id=?", Long.class, product);
    }

    private long count(UUID product, String metric) {
        return jdbc.queryForObject("SELECT " + metric + " FROM product_share_links WHERE product_id=?", Long.class, product);
    }
}
