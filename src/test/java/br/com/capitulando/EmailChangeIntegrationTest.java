package br.com.capitulando;

import br.com.capitulando.dto.auth.RegisterRequest;
import br.com.capitulando.repository.UserRepository;
import br.com.capitulando.security.JwtService;
import br.com.capitulando.service.AccountService;
import br.com.capitulando.service.MailService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmailChangeIntegrationTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    AccountService accounts;
    @Autowired
    UserRepository users;
    @Autowired
    JwtService jwt;
    @MockitoBean
    MailService mail;

    @Test
    void emailChangeRequiresPasswordAndConfirmationAndRevokesExistingJwt() throws Exception {
        String old = "old-" + UUID.randomUUID() + "@example.com", next = "new-" + UUID.randomUUID() + "@example.com";
        var result = accounts.register(new RegisterRequest("writer-" + UUID.randomUUID(), old, "Password123!"));
        accounts.verifyEmail(result.verificationToken());
        String token = jwt.generateAccessToken(users.findById(result.userId()).orElseThrow());
        mvc.perform(
                post("/auth/change-email").header("Authorization", "Bearer " + token).contentType("application/json")
                        .content("{\"email\":\"" + next + "\",\"currentPassword\":\"wrong\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(old, users.findById(result.userId()).orElseThrow().getEmail());
        mvc.perform(
                post("/auth/change-email").header("Authorization", "Bearer " + token).contentType("application/json")
                        .content("{\"email\":\"" + next + "\",\"currentPassword\":\"Password123!\"}"))
                .andExpect(status().isOk());
        assertFalse(users.findById(result.userId()).orElseThrow().isEmailVerified());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/login").contentType("application/json")
                .content("{\"email\":\"" + next + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isForbidden());
        var confirmation = ArgumentCaptor.forClass(String.class);
        verify(mail).sendVerificationEmail(eq(next), confirmation.capture());
        accounts.verifyEmail(confirmation.getValue());
        mvc.perform(post("/auth/login").contentType("application/json")
                .content("{\"email\":\"" + next + "\",\"password\":\"Password123!\"}")).andExpect(status().isOk());
    }

    @Test
    void smtpFailureRollsBackEmailChange() throws Exception {
        String old = "old-" + UUID.randomUUID() + "@example.com", next = "new-" + UUID.randomUUID() + "@example.com";
        var result = accounts.register(new RegisterRequest("writer-" + UUID.randomUUID(), old, "Password123!"));
        accounts.verifyEmail(result.verificationToken());
        String token = jwt.generateAccessToken(users.findById(result.userId()).orElseThrow());
        doThrow(new org.springframework.mail.MailSendException("offline")).when(mail).sendVerificationEmail(eq(next),
                anyString());
        mvc.perform(
                post("/auth/change-email").header("Authorization", "Bearer " + token).contentType("application/json")
                        .content("{\"email\":\"" + next + "\",\"currentPassword\":\"Password123!\"}"))
                .andExpect(status().isServiceUnavailable());
        assertEquals(old, users.findById(result.userId()).orElseThrow().getEmail());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }
}
