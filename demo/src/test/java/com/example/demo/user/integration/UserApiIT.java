package com.example.demo.user.integration;
import com.example.demo.auth.integration.AuthPostgresTestSupport;
import org.junit.jupiter.api.Test;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class UserApiIT extends AuthPostgresTestSupport {
    @Test void updateUser_shouldEnforcePermissionAndRejectMissingImage() throws Exception {
        var p=register("Alice");
        Long id=users.findByEmailIdentifier("alice@example.com").orElseThrow().getId();
        mvc.perform(put("/api/me").header("Authorization",p.access).contentType("application/json").content("{\"username\":\"Renamed\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("roles[0]").value("ROLE_USER"))
                .andExpect(jsonPath("roles.length()").value(1));
        mvc.perform(get("/api/me").header("Authorization",p.access)).andExpect(status().isOk())
                .andExpect(jsonPath("username").value("Renamed"))
                .andExpect(jsonPath("roles[0]").value("ROLE_USER"))
                .andExpect(jsonPath("roles.length()").value(1));
        jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN' ON CONFLICT DO NOTHING",id);
        mvc.perform(get("/api/me").header("Authorization",p.access)).andExpect(status().isOk())
                .andExpect(jsonPath("roles[0]").value("ROLE_ADMIN"))
                .andExpect(jsonPath("roles[1]").value("ROLE_USER"))
                .andExpect(jsonPath("roles.length()").value(2));
        jdbc.update("DELETE FROM user_roles WHERE user_id=? AND role_id IN (SELECT id FROM roles WHERE name='ADMIN')",id);
        mvc.perform(get("/api/me").header("Authorization",p.access)).andExpect(status().isOk())
                .andExpect(jsonPath("roles[0]").value("ROLE_USER"))
                .andExpect(jsonPath("roles.length()").value(1));
        mvc.perform(put("/api/me").header("Authorization",p.access).contentType("application/json").content("{\"profileImageId\":\"00000000-0000-4000-8000-000000000001\"}")).andExpect(status().isNotFound());
        jdbc.update("DELETE FROM user_roles WHERE user_id=?",id);
        mvc.perform(put("/api/me").header("Authorization",p.access).contentType("application/json").content("{\"displayName\":\"Forbidden\"}")).andExpect(status().isForbidden());
        org.assertj.core.api.Assertions.assertThat(users.findById(id).orElseThrow().getDisplayName()).isNull();
    }
}
