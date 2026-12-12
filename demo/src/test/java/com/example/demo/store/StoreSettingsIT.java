package com.example.demo.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.catalog.CatalogFixtures;
import com.example.demo.catalog.entity.ProductStatus;
import com.example.demo.catalog.storage.ProductImageStorage;
import com.example.demo.media.dto.response.ImageAccessResponse;
import com.example.demo.media.exception.ImageUploadNotFoundException;
import com.example.demo.media.service.MediaService;
import com.example.demo.user.service.UserService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StoreSettingsIT {
    private static final String ADMIN_PATH = "/api/admin/store-settings";
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final String FUTURE = NOW.plus(10, ChronoUnit.DAYS).toString();
    private static final String PAST = NOW.minus(10, ChronoUnit.DAYS).toString();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @MockitoBean MediaService media;
    @MockitoBean ProductImageStorage storage;

    private long adminId;
    private String admin;
    private String otherAdmin;
    private String customer;
    private UUID published;
    private UUID secondPublished;
    private UUID draft;
    private UUID ownImage;
    private UUID foreignImage;

    @BeforeEach
    void setUp() throws Exception {
        cleanup();
        ProductImageStorage.PreparedReadSigner signer = mock(ProductImageStorage.PreparedReadSigner.class);
        when(signer.signReadUrl(any())).thenReturn("https://images.test/product");
        when(storage.prepareReadSigner()).thenReturn(signer);
        published = tx.execute(s -> CatalogFixtures.persistReadyProduct(em).product().getId());
        secondPublished = tx.execute(s -> CatalogFixtures.persistReadyProduct(em).product().getId());
        draft = tx.execute(s -> CatalogFixtures.persistProduct(em, ProductStatus.DRAFT).product().getId());

        String adminEmail = UUID.randomUUID() + "@example.com";
        adminId = users.createVerifiedAccount(adminEmail, passwords.encode("Password 123"), Instant.now());
        String otherEmail = UUID.randomUUID() + "@example.com";
        long otherId = users.createVerifiedAccount(otherEmail, passwords.encode("Password 123"), Instant.now());
        jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", adminId);
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", otherId);
        admin = login(adminEmail);
        otherAdmin = login(otherEmail);
        String customerEmail = UUID.randomUUID() + "@example.com";
        users.createVerifiedAccount(customerEmail, passwords.encode("Password 123"), Instant.now());
        customer = login(customerEmail);

        ownImage = image(adminId);
        foreignImage = image(otherId);
        when(media.validateImageForAttachment(eq(adminId), eq(ownImage)))
                .thenReturn(new ImageAccessResponse(ownImage, "https://images.test/own"));
        doThrow(new ImageUploadNotFoundException()).when(media).validateImageForAttachment(anyLong(), eq(foreignImage));
        when(media.getSafeAttachedImages(any())).thenAnswer(call -> {
            Map<UUID, ImageAccessResponse> urls = new HashMap<>();
            for (UUID id : call.<Collection<UUID>>getArgument(0))
                urls.put(id, new ImageAccessResponse(id, "https://images.test/banner/" + id));
            return urls;
        });
    }

    @AfterEach
    void cleanup() {
        jdbc.execute("TRUNCATE users, categories CASCADE");
    }

    @Test
    void adminSavesConfigurationAndStorefrontShowsOnlyVisibleContent() throws Exception {
        mvc.perform(admin(get(ADMIN_PATH))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.store.name").value("Chạm Tech"))
                .andExpect(jsonPath("$.branches").isEmpty());

        String body = settings(0, """
                [{"name":"  Quận 1 ","address":"12 Lê Lợi","phone":"028 1234 5678","openingHours":"08:00-21:00","active":true},
                 {"name":"Kho","address":"Thủ Đức","phone":null,"openingHours":null,"active":false}]""",
                "[" + banner(ownImage, "Sale", "/products?category=laptop", true, null, null) + ","
                        + banner(ownImage, "Hidden", null, false, null, null) + ","
                        + banner(ownImage, "Later", null, true, FUTURE, null) + ","
                        + banner(ownImage, "Ended", null, true, null, PAST) + "]",
                "[\"" + secondPublished + "\",\"" + published + "\"]");
        mvc.perform(admin(put(ADMIN_PATH)).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.updatedBy").value(adminId))
                .andExpect(jsonPath("$.store.hotline").value("1900 1234"))
                .andExpect(jsonPath("$.branches[0].name").value("Quận 1"))
                .andExpect(jsonPath("$.branches[1].active").value(false))
                .andExpect(jsonPath("$.banners.length()").value(4))
                .andExpect(jsonPath("$.banners[0].imageUrl").value("https://images.test/banner/" + ownImage))
                .andExpect(jsonPath("$.featuredProductIds[0]").value(secondPublished.toString()))
                .andExpect(jsonPath("$.featuredProducts[1].id").value(published.toString()));

        mvc.perform(get("/api/store")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.store.email").value("support@chamtech.vn"))
                .andExpect(jsonPath("$.branches.length()").value(1))
                .andExpect(jsonPath("$.branches[0].address").value("12 Lê Lợi"));
        mvc.perform(get("/api/homepage")).andExpect(status().isOk())
                .andExpect(jsonPath("$.banners.length()").value(1))
                .andExpect(jsonPath("$.banners[0].title").value("Sale"))
                .andExpect(jsonPath("$.banners[0].linkPath").value("/products?category=laptop"))
                .andExpect(jsonPath("$.featuredProducts.length()").value(2))
                .andExpect(jsonPath("$.featuredProducts[0].id").value(secondPublished.toString()));

        // A product unpublished after saving disappears from the homepage without a new save.
        jdbc.update("UPDATE products SET status='DRAFT' WHERE id=?", secondPublished);
        mvc.perform(get("/api/homepage")).andExpect(jsonPath("$.featuredProducts.length()").value(1))
                .andExpect(jsonPath("$.featuredProducts[0].id").value(published.toString()));

        JsonNode revisions = body(mvc.perform(admin(get(ADMIN_PATH + "/revisions"))).andExpect(status().isOk()));
        assertThat(revisions.path("totalElements").asLong()).isEqualTo(1);
        assertThat(revisions.path("items").get(0).path("actorUserId").asLong()).isEqualTo(adminId);
        assertThat(revisions.path("items").get(0).path("snapshot").path("branches").size()).isEqualTo(2);
    }

    @Test
    void staleVersionIsRejectedAndKeepsSavedConfiguration() throws Exception {
        mvc.perform(admin(put(ADMIN_PATH)).contentType("application/json").content(settings(0, "[]", "[]", "[]")))
                .andExpect(status().isOk());
        mvc.perform(put(ADMIN_PATH).header("Authorization", otherAdmin).contentType("application/json")
                        .content(settings(0, "[]", "[]", "[]").replace("Chạm Tech", "Overwrite")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STORE_SETTINGS_STALE"));
        mvc.perform(admin(get(ADMIN_PATH))).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.store.name").value("Chạm Tech"));
    }

    @Test
    void invalidFieldsAndUnusableReferencesAreRejectedWithoutChanges() throws Exception {
        mvc.perform(admin(put(ADMIN_PATH)).contentType("application/json")
                        .content("{\"expectedVersion\":0,\"store\":{\"name\":\"X\"},\"branches\":[],\"banners\":[],\"extra\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STORE_SETTINGS_INVALID"))
                .andExpect(jsonPath("$.fieldErrors['featuredProductIds']").exists())
                .andExpect(jsonPath("$.fieldErrors['extra']").exists());

        String invalid = settings(0, "[{\"name\":\"<b>\",\"address\":\" \",\"phone\":\"abc\",\"openingHours\":null,\"active\":true}]",
                "[" + banner(ownImage, "Bad link", "https://evil.example", true, "2026-12-20T00:00:00Z",
                        "2026-12-19T00:00:00Z") + "]", "[]");
        mvc.perform(admin(put(ADMIN_PATH)).contentType("application/json").content(invalid))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors['branches[0].name']").exists())
                .andExpect(jsonPath("$.fieldErrors['branches[0].address']").exists())
                .andExpect(jsonPath("$.fieldErrors['branches[0].phone']").exists())
                .andExpect(jsonPath("$.fieldErrors['banners[0].linkPath']").exists())
                .andExpect(jsonPath("$.fieldErrors['banners[0].endsAt']").exists());

        mvc.perform(admin(put(ADMIN_PATH)).contentType("application/json").content(settings(0, "[]",
                        "[" + banner(foreignImage, "Not mine", null, true, null, null) + "]",
                        "[\"" + draft + "\",\"" + UUID.randomUUID() + "\"]")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("STORE_SETTINGS_REFERENCE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors['banners[0].imageId']").exists())
                .andExpect(jsonPath("$.fieldErrors['featuredProductIds[0]']").exists())
                .andExpect(jsonPath("$.fieldErrors['featuredProductIds[1]']").exists());

        mvc.perform(admin(put(ADMIN_PATH)).contentType("text/plain").content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(admin(get(ADMIN_PATH))).andExpect(jsonPath("$.version").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM store_settings_revisions", Long.class)).isZero();
    }

    @Test
    void keptBannerImagesDoNotNeedTheEditorToOwnThem() throws Exception {
        String banners = "[" + banner(ownImage, "Sale", null, true, null, null) + "]";
        mvc.perform(admin(put(ADMIN_PATH)).contentType("application/json").content(settings(0, "[]", banners, "[]")))
                .andExpect(status().isOk());
        mvc.perform(put(ADMIN_PATH).header("Authorization", otherAdmin).contentType("application/json")
                        .content(settings(1, "[]", banners.replace("Sale", "Sale 2"), "[]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.banners[0].title").value("Sale 2"));
    }

    @Test
    void onlyAdministratorsReachAdminPathsWhilePublicReadsAreOpen() throws Exception {
        mvc.perform(get(ADMIN_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_PATH).header("Authorization", customer)).andExpect(status().isForbidden());
        mvc.perform(put(ADMIN_PATH).header("Authorization", customer).contentType("application/json")
                .content(settings(0, "[]", "[]", "[]"))).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_PATH + "/revisions").header("Authorization", customer)).andExpect(status().isForbidden());
        mvc.perform(admin(get(ADMIN_PATH + "/revisions").param("size", "0"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/store")).andExpect(status().isOk()).andExpect(jsonPath("$.store.name").value("Chạm Tech"));
        mvc.perform(get("/api/homepage")).andExpect(status().isOk()).andExpect(jsonPath("$.banners").isEmpty())
                .andExpect(jsonPath("$.featuredProducts").isEmpty());
    }

    private String settings(long version, String branches, String banners, String featured) {
        return """
                {"expectedVersion":%d,
                 "store":{"name":"Chạm Tech","hotline":"1900 1234","email":"support@chamtech.vn"},
                 "branches":%s,"banners":%s,"featuredProductIds":%s}
                """.formatted(version, branches, banners, featured);
    }

    private String banner(UUID image, String title, String link, boolean active, String startsAt, String endsAt) {
        return """
                {"imageId":"%s","title":"%s","subtitle":null,"linkPath":%s,"active":%s,"startsAt":%s,"endsAt":%s}
                """.formatted(image, title, quoted(link), active, quoted(startsAt), quoted(endsAt));
    }

    private static String quoted(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private UUID image(long owner) {
        UUID id = UUID.randomUUID();
        Instant created = NOW.minus(1, ChronoUnit.HOURS);
        jdbc.update("""
                INSERT INTO image_uploads(id, owner_user_id, staging_key, final_key, content_type, status, expires_at, created_at)
                VALUES (?, ?, ?, ?, 'image/png', 'COMPLETED', ?, ?)
                """, id, owner, "staging/" + id, "images/" + id, java.sql.Timestamp.from(NOW.plus(1, ChronoUnit.DAYS)),
                java.sql.Timestamp.from(created));
        return id;
    }

    private String login(String email) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("identifier", email, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", admin);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
