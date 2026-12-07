package br.com.capitulando;

import br.com.capitulando.dto.auth.RegisterRequest;
import br.com.capitulando.model.AuthTokenPurpose;
import br.com.capitulando.repository.AuthTokenRepository;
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
import java.time.Instant;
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
        @Autowired
        AuthTokenRepository tokens;
        @MockitoBean
        MailService mail;

        @Test
        void emailChangeRequiresPasswordAndConfirmationAndRevokesExistingJwt() throws Exception {
                String old = "old-" + UUID.randomUUID() + "@example.com",
                                next = "new-" + UUID.randomUUID() + "@example.com";
                var result = accounts.register(new RegisterRequest("writer-" + UUID.randomUUID(), old, "Password123!"));
                accounts.verifyEmail(result.verificationToken());
                String token = jwt.generateAccessToken(users.findById(result.userId()).orElseThrow());
                mvc.perform(
                                post("/auth/change-email").header("Authorization", "Bearer " + token)
                                                .contentType("application/json")
                                                .content("{\"email\":\"" + next + "\",\"currentPassword\":\"wrong\"}"))
                                .andExpect(status().isBadRequest());
                assertEquals(old, users.findById(result.userId()).orElseThrow().getEmail());
                mvc.perform(
                                post("/auth/change-email").header("Authorization", "Bearer " + token)
                                                .contentType("application/json")
                                                .content("{\"email\":\"" + next
                                                                + "\",\"currentPassword\":\"Password123!\"}"))
                                .andExpect(status().isOk());
                assertFalse(users.findById(result.userId()).orElseThrow().isEmailVerified());
                mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                                .andExpect(status().isUnauthorized());
                mvc.perform(post("/auth/login").contentType("application/json")
                                .content("{\"email\":\"" + next + "\",\"password\":\"Password123!\"}"))
                                .andExpect(status().isForbidden());
                var confirmation = ArgumentCaptor.forClass(String.class);
                verify(mail).sendVerificationEmail(eq(next), confirmation.capture());
                accounts.verifyEmail(confirmation.getValue());
                mvc.perform(post("/auth/login").contentType("application/json")
                                .content("{\"email\":\"" + next + "\",\"password\":\"Password123!\"}"))
                                .andExpect(status().isOk());
        }

        @Test
        void smtpFailureRollsBackEmailChange() throws Exception {
                String old = "old-" + UUID.randomUUID() + "@example.com",
                                next = "new-" + UUID.randomUUID() + "@example.com";
                var result = accounts.register(new RegisterRequest("writer-" + UUID.randomUUID(), old, "Password123!"));
                accounts.verifyEmail(result.verificationToken());
                String token = jwt.generateAccessToken(users.findById(result.userId()).orElseThrow());
                doThrow(new org.springframework.mail.MailSendException("offline")).when(mail).sendVerificationEmail(
                                eq(next),
                                anyString());
                mvc.perform(
                                post("/auth/change-email").header("Authorization", "Bearer " + token)
                                                .contentType("application/json")
                                                .content("{\"email\":\"" + next
                                                                + "\",\"currentPassword\":\"Password123!\"}"))
                                .andExpect(status().isServiceUnavailable());
                assertEquals(old, users.findById(result.userId()).orElseThrow().getEmail());
                mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        }

        @Test
        void resendReplacesTheOriginalLinkAndLimitsRepeatRequestsWithoutRevealingAccounts() throws Exception {
                String email = "resend-" + UUID.randomUUID() + "@example.com";
                var registration = accounts
                                .register(new RegisterRequest("writer-" + UUID.randomUUID(), email, "Password123!"));

                String genericResponse = resend("missing@example.com");
                assertEquals(genericResponse, resend(email));
                verifyNoInteractions(mail);

                var original = tokens.findAllByUser_IdAndPurposeAndConsumedAtIsNull(registration.userId(),
                                AuthTokenPurpose.EMAIL_VERIFICATION).getFirst();
                original.setCreatedAt(Instant.now().minusSeconds(61));
                tokens.saveAndFlush(original);
                doThrow(new org.springframework.mail.MailSendException("offline")).when(mail)
                                .sendVerificationEmail(eq(email), anyString());
                assertEquals(genericResponse, resend(email));
                assertFalse(tokens.findById(original.getId()).orElseThrow().isConsumed());
                reset(mail);

                assertEquals(genericResponse, resend(email));
                assertEquals(genericResponse, resend(email));
                var replacement = ArgumentCaptor.forClass(String.class);
                verify(mail).sendVerificationEmail(eq(email), replacement.capture());
                mvc.perform(post("/auth/verify-email").contentType("application/json")
                                .content("{\"token\":\"" + registration.verificationToken() + "\"}"))
                                .andExpect(status().isBadRequest());
                accounts.verifyEmail(replacement.getValue());
                assertTrue(users.findById(registration.userId()).orElseThrow().isEmailVerified());
                assertEquals(genericResponse, resend(email));
                verifyNoMoreInteractions(mail);
        }

        private String resend(String email) throws Exception {
                return mvc.perform(post("/auth/resend-verification").contentType("application/json")
                                .content("{\"email\":\"" + email + "\"}"))
                                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        }
}
