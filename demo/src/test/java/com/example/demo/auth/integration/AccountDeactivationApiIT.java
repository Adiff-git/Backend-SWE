package com.example.demo.auth.integration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
class AccountDeactivationApiIT extends AuthPostgresTestSupport {
    @org.springframework.beans.factory.annotation.Autowired com.example.demo.auth.service.impl.InactiveAccountPurgeService purge;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.example.demo.storage.service.ObjectStorageService storage;

    private org.springframework.test.web.servlet.ResultActions deactivate(Pair who,String password) throws Exception {
        return mvc.perform(post("/api/auth/account/deactivate").header("Authorization",who.access).contentType("application/json").content(json.writeValueAsString(Map.of("currentPassword",password))));
    }
    @Test void deactivate_shouldSetInactiveKeepTheRowAndBlockEverySession() throws Exception {
        Pair first=register("Alice");
        Pair other=pair(mvc.perform(post("/api/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("identifier","Alice","password","Password 123")))).andExpect(status().isOk()).andReturn());
        deactivate(first,"Password 123").andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT account_status FROM users",String.class)).isEqualTo("INACTIVE");
        assertThat(access(first)).isEqualTo(401);
        assertThat(access(other)).isEqualTo(401);
        refresh(first.refresh).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM authentication_sessions WHERE revocation_reason='ACCOUNT_DEACTIVATED'",Integer.class)).isEqualTo(2);
        mvc.perform(post("/api/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("identifier","Alice","password","Wrong password")))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT account_status FROM users",String.class)).isEqualTo("INACTIVE");
    }
    @Test void login_shouldReactivateADeactivatedAccount() throws Exception {
        Pair first=register("Alice");
        deactivate(first,"Password 123").andExpect(status().isNoContent());
        Pair again=pair(mvc.perform(post("/api/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("identifier","alice@example.com","password","Password 123")))).andExpect(status().isOk()).andReturn());
        assertThat(jdbc.queryForObject("SELECT account_status FROM users",String.class)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT deactivated_at FROM users",java.sql.Timestamp.class)).isNull();
        assertThat(access(again)).isEqualTo(200);
    }
    @Test void purge_shouldFreeUsernamesAndEmailsWithoutDependingOnPlaceholderAvailability() throws Exception {
        Pair old = register("Alice");
        Pair recent = register("Bob");
        Pair second = register("Carol");
        Pair collision = register("David");
        long oldId = jdbc.queryForObject("SELECT id FROM users WHERE email='alice@example.com'", Long.class);
        jdbc.update("UPDATE users SET username=? WHERE email='david@example.com'", "Deleted-" + oldId);
        deactivate(old,"Password 123").andExpect(status().isNoContent());
        deactivate(second,"Password 123").andExpect(status().isNoContent());
        deactivate(recent,"Password 123").andExpect(status().isNoContent());
        jdbc.update("UPDATE users SET deactivated_at=now()-interval '30 days' WHERE email IN ('alice@example.com','carol@example.com')");

        login("Alice").andExpect(status().isUnauthorized());
        assertThat(purge.purgeDue()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username IS NULL AND email IS NULL"
                + " AND password IS NULL AND purged_at IS NOT NULL", Integer.class)).isEqualTo(2);
        assertThat(access(collision)).isEqualTo(200);
        login("Bob").andExpect(status().isOk());
        register("Alice");
        assertThat(purge.purgeDue()).isZero();
    }

    @Test void purge_shouldWaitForPointsSettlementAndDeleteProfileMedia() throws Exception {
        Pair account = register("Alice");
        long owner = jdbc.queryForObject("SELECT id FROM users", Long.class);
        var image = java.util.UUID.randomUUID();
        String staging = "staging/users/" + owner + "/" + image;
        String finalKey = "images/users/" + owner + "/" + image;
        jdbc.update("""
                INSERT INTO image_uploads(id,owner_user_id,staging_key,final_key,content_type,status,created_at,expires_at)
                VALUES (?,?,?,?,'image/png','COMPLETED',now()-interval '32 days',now()-interval '31 days')
                """, image, owner, staging, finalKey);
        jdbc.update("UPDATE users SET profile_image_id=?, points=100 WHERE id=?", image, owner);
        deactivate(account,"Password 123").andExpect(status().isNoContent());
        jdbc.update("UPDATE users SET deactivated_at=now()-interval '31 days' WHERE id=?", owner);

        login("Alice").andExpect(status().isUnauthorized());
        assertThat(purge.purgeDue()).isZero();
        jdbc.update("UPDATE users SET points=0 WHERE id=?", owner);
        assertThat(purge.purgeDue()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM image_uploads WHERE id=?", Integer.class, image)).isZero();
        org.mockito.Mockito.doThrow(new com.example.demo.storage.exception.StorageUnavailableException())
                .doNothing().when(storage).deleteUserImage(finalKey);
        purge.deleteQueuedMedia();
        assertThat(jdbc.queryForList("SELECT object_key FROM account_media_deletions", String.class))
                .containsExactly(finalKey);
        jdbc.update("UPDATE account_media_deletions SET ready_at=now()-interval '1 minute'");
        purge.deleteQueuedMedia();
        org.mockito.Mockito.verify(storage).deleteStaging(staging);
        org.mockito.Mockito.verify(storage, org.mockito.Mockito.times(2)).deleteUserImage(finalKey);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_media_deletions", Integer.class)).isZero();
    }

    private org.springframework.test.web.servlet.ResultActions login(String identifier) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier",identifier,"password","Password 123"))));
    }

    @Test void deactivate_shouldKeepAccountForWrongPasswordOrNoSession() throws Exception {
        Pair first=register("Alice");
        deactivate(first,"Wrong password").andExpect(status().isBadRequest());
        assertThat(access(first)).isEqualTo(200);
        mvc.perform(post("/api/auth/account/deactivate").contentType("application/json").content(json.writeValueAsString(Map.of("currentPassword","Password 123")))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT account_status FROM users",String.class)).isEqualTo("ACTIVE");
    }
}
