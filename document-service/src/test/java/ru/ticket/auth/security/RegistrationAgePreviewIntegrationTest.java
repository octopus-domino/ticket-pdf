package ru.ticket.auth.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "server.address=127.0.0.1", "app.legal.mode=DRAFT", "app.rate-limit.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:s32_age_preview;DB_CLOSE_DELAY=-1",
        "app.frontend-url=http://localhost:5173", "jwt.secret=synthetic-age-preview-test-key-1234567",
        "spring.security.oauth2.client.registration.google.client-id=synthetic-client",
        "spring.security.oauth2.client.registration.google.client-secret=synthetic-secret",
        "spring.mail.host=localhost", "SMTP_HOST=localhost",
        "SMTP_USER=age-test@example.invalid", "EMAIL_FROM=age-test@example.invalid"
})
@ActiveProfiles("s32-age-preview")
@AutoConfigureMockMvc
class RegistrationAgePreviewIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired OAuth2SuccessHandler google;
    @Autowired JdbcTemplate db;

    @Test
    void emailRequiresExplicitAdultSelectionAndDraftCreatesNoConsent() throws Exception {
        String request = """
                {"email":"preview-email@example.invalid","password":"synthetic-password"%s}
                """;
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(""))).andExpect(status().isBadRequest());
        for (String age : List.of("AGE_14_17", "UNDER_14")) {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(request.formatted(", \"ageCategory\": \"" + age + "\"")))
                    .andExpect(status().isForbidden());
        }
        assertEquals(0, accountCount("preview-email@example.invalid"));
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(", \"ageCategory\": \"ADULT\""))).andExpect(status().isCreated());
        assertEquals(1, accountCount("preview-email@example.invalid"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(""))).andExpect(status().isOk());
        assertNoConsent();
    }

    @Test
    void firstOauthLoginUsesSameGateButExistingAccountSignInRemainsAvailable() throws Exception {
        var response = googleSignIn();
        assertEquals("http://localhost:5173/auth/callback?age-preview=1", response.getRedirectedUrl());
        String cookieHeader = response.getHeader("Set-Cookie");
        assertNotNull(cookieHeader);
        var cookie = new Cookie(OAuthLegalFlow.COOKIE,
                cookieHeader.substring(OAuthLegalFlow.COOKIE.length() + 1, cookieHeader.indexOf(';')));
        mvc.perform(post("/api/auth/oauth-legal").contentType(MediaType.APPLICATION_JSON)
                .header(RegistrationAgePreview.HEADER, "ADULT")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/oauth-legal").contentType(MediaType.APPLICATION_JSON)
                .cookie(cookie)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/oauth-legal").contentType(MediaType.APPLICATION_JSON)
                .cookie(cookie).header(RegistrationAgePreview.HEADER, "AGE_14_17"))
                .andExpect(status().isForbidden());
        assertEquals(0, accountCount("preview-oauth@example.invalid"));
        mvc.perform(post("/api/auth/oauth-legal").contentType(MediaType.APPLICATION_JSON)
                .cookie(cookie).header(RegistrationAgePreview.HEADER, "ADULT"))
                .andExpect(status().isCreated());
        assertEquals(1, accountCount("preview-oauth@example.invalid"));
        assertTrue(googleSignIn().getRedirectedUrl().contains("/auth/callback?token="));
        assertNoConsent();
    }

    private MockHttpServletResponse googleSignIn() throws Exception {
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_USER"));
        var token = OidcIdToken.withTokenValue("synthetic").subject("age-preview")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
                .claim("email", "preview-oauth@example.invalid").claim("email_verified", true).build();
        var user = new DefaultOidcUser(authorities, token);
        var response = new MockHttpServletResponse();
        google.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new UsernamePasswordAuthenticationToken(user, null, authorities));
        return response;
    }

    private int accountCount(String email) {
        return db.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
    }

    private void assertNoConsent() {
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM user_legal_acceptances", Integer.class));
    }
}
