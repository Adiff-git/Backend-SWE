package com.example.demo.auth.integration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
@org.springframework.test.context.TestPropertySource(properties = "security.password-reset.email-limit-per-hour=50")
class PasswordResetApiIT extends AuthPostgresTestSupport {
    @MockitoBean JavaMailSender sender;
    private void ask(String email) throws Exception {
        mvc.perform(post("/api/auth/password-reset/request").contentType("application/json").content(json.writeValueAsString(Map.of("email",email)))).andExpect(status().isAccepted());
    }
    private org.springframework.test.web.servlet.ResultActions reset(String token,String password) throws Exception {
        return mvc.perform(post("/api/auth/password-reset").contentType("application/json").content(json.writeValueAsString(Map.of("token",token,"newPassword",password))));
    }
    private String emailedToken() {
        ArgumentCaptor<SimpleMailMessage> mail=ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender,timeout(5000)).send(mail.capture());
        String text=mail.getValue().getText();
        int at=text.indexOf("token=")+6;
        return text.substring(at,text.indexOf('\n',at));
    }
    @Test void reset_shouldSetPasswordRevokeSessionsAndUseTheLinkUp() throws Exception {
        Pair first=register("Alice");
        ask("Alice@Example.com");
        String token=emailedToken();
        reset(token,"Replacement 123").andExpect(status().isNoContent());
        assertThat(access(first)).isEqualTo(401);
        assertThat(sessions.findAll()).allMatch(s->s.getRevokedAt()!=null);
        mvc.perform(post("/api/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("identifier","Alice","password","Replacement 123")))).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("identifier","Alice","password","Password 123")))).andExpect(status().isUnauthorized());
        reset(token,"Another 12345").andExpect(status().isUnprocessableEntity());
    }
    @Test void request_shouldSendNothingForUnknownEmailButStillAnswer202() throws Exception {
        ask("nobody@example.com");
        verify(sender,after(500).never()).send(org.mockito.ArgumentMatchers.any(SimpleMailMessage.class));
    }
    @Test void request_shouldSendNothingForInactiveAccount() throws Exception {
        register("Alice");
        jdbc.update("UPDATE users SET account_status='INACTIVE'");
        ask("alice@example.com");
        verify(sender,after(500).never()).send(org.mockito.ArgumentMatchers.any(SimpleMailMessage.class));
    }
    @Test void request_shouldIgnoreUnverifiedAndPasswordlessAccounts() throws Exception {
        register("Alice");
        register("Bob");
        jdbc.update("UPDATE users SET email_verified_at=NULL WHERE email='alice@example.com'");
        jdbc.update("UPDATE users SET password=NULL WHERE email='bob@example.com'");
        ask("alice@example.com");
        ask("bob@example.com");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens", Integer.class)).isZero();
        verify(sender, after(500).never()).send(org.mockito.ArgumentMatchers.any(SimpleMailMessage.class));
    }

    @Test void passwordChange_shouldInvalidateOutstandingReset() throws Exception {
        Pair who = register("Alice");
        ask("alice@example.com");
        String token = emailedToken();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/auth/password")
                .header("Authorization", who.access).contentType("application/json")
                .content(json.writeValueAsString(Map.of("currentPassword", "Password 123", "newPassword", "Changed 12345"))))
                .andExpect(status().isNoContent());
        reset(token, "Replacement 123").andExpect(status().isUnprocessableEntity());
    }

    @Test void reset_shouldRejectUnknownTokenAndKeepTheLinkAfterAWeakPassword() throws Exception {
        register("Alice");
        reset("not-a-real-token","Replacement 123").andExpect(status().isUnprocessableEntity());
        ask("alice@example.com");
        String token=emailedToken();
        reset(token,"short").andExpect(status().isBadRequest());
        reset(token,"Replacement 123").andExpect(status().isNoContent());
    }
    @Test void reset_shouldNotWorkOnceTheAccountWasDeactivated() throws Exception {
        register("Alice");
        ask("alice@example.com");
        String token=emailedToken();
        jdbc.update("UPDATE users SET account_status='INACTIVE'");
        reset(token,"Replacement 123").andExpect(status().isUnprocessableEntity());
    }
}
