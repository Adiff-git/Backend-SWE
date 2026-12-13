package com.example.demo.auth.integration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
class AccountDeactivationApiIT extends AuthPostgresTestSupport {
    @org.springframework.beans.factory.annotation.Autowired com.example.demo.auth.service.impl.InactiveAccountPurgeService purge;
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
    @Test void purge_shouldFreeTheEmailAfterRetentionAndKeepRecentAndReactivatedAccounts() throws Exception {
        Pair old=register("Alice");
        Pair recent=register("Bob");
        Pair back=register("Carol");
        deactivate(old,"Password 123").andExpect(status().isNoContent());
        deactivate(recent,"Password 123").andExpect(status().isNoContent());
        deactivate(back,"Password 123").andExpect(status().isNoContent());
        jdbc.update("UPDATE users SET deactivated_at=now()-interval '31 days' WHERE email IN ('alice@example.com','carol@example.com')");
        mvc.perform(post("/api/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("identifier","Carol","password","Password 123")))).andExpect(status().isOk());
        assertThat(purge.purgeDue()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email='alice@example.com'",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username LIKE 'deleted-%' AND password IS NULL AND account_status='INACTIVE'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE email='bob@example.com'",String.class)).isEqualTo("INACTIVE");
        assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE email='carol@example.com'",String.class)).isEqualTo("ACTIVE");
        register("Alice");
        assertThat(purge.purgeDue()).isZero();
    }
    @Test void deactivate_shouldKeepAccountForWrongPasswordOrNoSession() throws Exception {
        Pair first=register("Alice");
        deactivate(first,"Wrong password").andExpect(status().isBadRequest());
        assertThat(access(first)).isEqualTo(200);
        mvc.perform(post("/api/auth/account/deactivate").contentType("application/json").content(json.writeValueAsString(Map.of("currentPassword","Password 123")))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT account_status FROM users",String.class)).isEqualTo("ACTIVE");
    }
}
