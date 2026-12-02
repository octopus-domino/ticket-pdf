package ru.ticket.legal;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import ru.ticket.auth.domain.Role;
import ru.ticket.auth.domain.User;
import ru.ticket.auth.repository.UserRepository;
import ru.ticket.auth.security.OAuth2SuccessHandler;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.ticket.legal.LegalModels.Channel;
import ru.ticket.legal.LegalModels.Presentation;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:legal_integration;DB_CLOSE_DELAY=-1",
        "app.legal.mode=ACCEPTANCE_REQUIRED",
        "app.rate-limit.enabled=false",
        "app.frontend-url=http://localhost:5173",
        "app.cookie-secure=false",
        "spring.security.oauth2.client.registration.google.client-id=synthetic-client",
        "spring.security.oauth2.client.registration.google.client-secret=synthetic-secret",
        "spring.mail.host=localhost", "spring.mail.port=25",
        "SMTP_HOST=localhost", "SMTP_USER=synthetic-user@example.invalid", "EMAIL_FROM=synthetic-user@example.invalid", "jwt.secret=synthetic-legal-integration-test-key-1234567"
})
@AutoConfigureMockMvc
class LegalAcceptanceIntegrationTest {
    private static final String V1 = "2fb8db00-f4a7-4142-a1a0-d9d2fa06eff1";
    private static final String V2 = "2fb8db00-f4a7-4142-a1a0-d9d2fa06eff2";
    private static final String DRAFT = "2fb8db00-f4a7-4142-a1a0-d9d2fa06eff3";
    private static final String PRIVACY = "2fb8db00-f4a7-4142-a1a0-d9d2fa06eff4";
    private static final String OAUTH_EMAIL = "oauth-legal-fixture@example.invalid";
    private static final String REGISTER_EMAIL = "mail-legal-fixture@example.invalid";
    private static final String CONTENT = "# Synthetic terms\n\nSynthetic fixture.\n";
    private static final OffsetDateTime START = OffsetDateTime.parse("2020-01-01T00:00:00Z");
    private static final OffsetDateTime LATER = OffsetDateTime.parse("2021-01-01T00:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired LegalService legal;
    @Autowired TransactionTemplate transactions;
    @Autowired OAuth2SuccessHandler google;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;

    @DynamicPropertySource
    static void disposableDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("CODOC_LEGAL_POSTGRES_TEST_URL");
        if (url == null || url.isBlank()) return;
        if (!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/codoc_legal_test")) {
            throw new IllegalArgumentException("Only a dedicated loopback codoc_legal_test database is permitted");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", () -> System.getenv("CODOC_LEGAL_POSTGRES_TEST_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("CODOC_LEGAL_POSTGRES_TEST_PASSWORD"));
        registry.add("spring.sql.init.mode", () -> "always");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    @BeforeEach
    void seed() throws Exception {
        db.update("DELETE FROM user_legal_acceptances");
        db.update("DELETE FROM users WHERE email IN (?, ?)", REGISTER_EMAIL, OAUTH_EMAIL);
        db.update("DELETE FROM legal_document_versions");
        insert(V1, "TERMS_OF_USE", "1.0", "ru", CONTENT, "PUBLISHED", START, true);
        insert(DRAFT, "TERMS_OF_USE", "draft", "ru", "# Draft {{FIXTURE}}\n", "DRAFT", LATER, true);
        insert(PRIVACY, "PRIVACY_POLICY", "1.0", "ru", "# Synthetic privacy\n", "PUBLISHED", START, false);
    }

    @Test
    void publicReadingFallsBackAndOnlyServesVerifiedPublishedText() throws Exception {
        mvc.perform(get("/api/legal/documents/TERMS_OF_USE?locale=nl"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version.locale").value("ru"))
                .andExpect(jsonPath("$.version.contentHash").value(hash(CONTENT)))
                .andExpect(jsonPath("$.content").value(CONTENT));
        mvc.perform(get("/api/legal/documents/TERMS_OF_USE/versions/draft"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LEGAL_NOT_PUBLISHED"));
        mvc.perform(get("/api/account/legal/status")).andExpect(status().isUnauthorized());

        insert(V2, "TERMS_OF_USE", "2.0", "ru", "# Scheduled terms\n", "PUBLISHED",
                OffsetDateTime.parse("2099-01-01T00:00:00Z"), true);
        mvc.perform(get("/api/legal/documents/TERMS_OF_USE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version.id").value(V1));
        db.update("UPDATE legal_document_versions SET content = ? WHERE id = ?", "# Changed\n", V1);
        mvc.perform(get("/api/legal/documents/TERMS_OF_USE"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("LEGAL_UNAVAILABLE"));
    }

    @Test
    void registrationAndConfirmationAreAtomicAndScopedToTheAccount() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registration(null)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registration(payload(DRAFT, "ru", "# Draft {{FIXTURE}}\n"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LEGAL_VERSION_CHANGED"));
        assertEquals(0, accountCount(REGISTER_EMAIL));

        var response = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registration(payload(V1, "ru", CONTENT))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String bearer = "Bearer " + json.readTree(response.getContentAsString()).get("accessToken").asText();

        mvc.perform(get("/api/account/legal/status").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.acceptance.channel").value("EMAIL_REGISTRATION"));
        mvc.perform(post("/api/account/legal/acceptances").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload(V1, "en", CONTENT))))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/account/legal/acceptances").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload(V1, "ru", CONTENT))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.acceptance.channel").value("EMAIL_REGISTRATION"));
        mvc.perform(get("/api/account/legal/acceptances").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(post("/api/auth/refresh").cookie(response.getCookie("refresh_token")))
                .andExpect(status().isOk());

        insert(V2, "TERMS_OF_USE", "2.0", "ru", "# Replacement\n", "PUBLISHED", LATER, true);
        mvc.perform(get("/api/account/legal/status").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.current.id").value(V2))
                .andExpect(jsonPath("$.acceptance").doesNotExist());
        mvc.perform(get("/api/legal/documents/TERMS_OF_USE/versions/1.0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").value(CONTENT));
    }

    @Test
    void existingOwnerCanAuthorAndExportWithoutAccepting() throws Exception {
        String email = "existing-legal-fixture@example.invalid";
        String password = "isolated-test-password";
        var owner = users.save(new User(email, passwords.encode(password), "Fixture owner", Role.USER));
        db.update("UPDATE users SET created_at = ? WHERE id = ?", START.minusDays(1), owner.getId());
        var signedIn = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String bearer = "Bearer " + json.readTree(signedIn.getContentAsString()).get("accessToken").asText();

        var created = mvc.perform(post("/api/workspace/documents").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Fixture document\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String documentId = json.readTree(created.getContentAsString()).get("id").asText();
        mvc.perform(put("/api/workspace/documents/{id}/content", documentId).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"{\\\"edited\\\":true}\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/workspace/documents/{id}", documentId).header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").value("{\"edited\":true}"));
        mvc.perform(get("/api/profile").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        var other = users.save(new User("unrelated-data-request@example.invalid", passwords.encode(password),
                "Unrelated fixture", Role.USER));
        var otherSession = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", other.getEmail(), "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String otherBearer = "Bearer " + json.readTree(otherSession.getContentAsString()).get("accessToken").asText();
        mvc.perform(get("/api/workspace/documents/{id}", documentId).header("Authorization", otherBearer))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/export/svg").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"slides\":[{\"width\":120,\"height\":90}]}"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/svg+xml"));
        mvc.perform(post("/api/journeys").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"kind":"GIFT","title":"Fixture gift","data":{"amount":"1000","valid_until":"2100-01-01"},
                         "recipients":["Fixture recipient"]}
                        """))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].document.id").isString());
        mvc.perform(delete("/api/workspace/documents/{id}", documentId).header("Authorization", bearer))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/account/legal/acceptances").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void removedAccountCannotUsePreviouslyIssuedAccessOrRefreshToken() throws Exception {
        String email = "s32-revoked-subject@example.invalid";
        String password = "isolated-test-password";
        var account = users.save(new User(email, passwords.encode(password), "Fixture subject", Role.USER));
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String bearer = "Bearer " + json.readTree(login.getContentAsString()).get("accessToken").asText();
        Cookie refresh = login.getCookie("refresh_token");
        assertNotNull(refresh);
        mvc.perform(get("/api/workspace/tree").header("Authorization", bearer)).andExpect(status().isOk());

        // This fixture has no dependent data. The test only checks credential invalidation.
        users.deleteById(account.getId());
        users.save(new User(email, passwords.encode(password), "New fixture account", Role.USER));
        mvc.perform(get("/api/workspace/tree").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").cookie(refresh)).andExpect(status().isUnauthorized());
    }

    @Test
    void failedStorageWriteDoesNotActivateAnAccount() throws Exception {
        db.execute("ALTER TABLE user_legal_acceptances ADD CONSTRAINT fixture_failure CHECK (1 = 0)");
        try {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(registration(payload(V1, "ru", CONTENT))))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("LEGAL_UNAVAILABLE"));
            assertEquals(0, accountCount(REGISTER_EMAIL));
        } finally {
            db.execute("ALTER TABLE user_legal_acceptances DROP CONSTRAINT fixture_failure");
        }
    }

    @Test
    void oauthFirstLoginUsesOnlyAProofCookieUntilExplicitAcceptance() throws Exception {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        google.onAuthenticationSuccess(request, response, oauth(true));
        assertEquals("http://localhost:5173/auth/callback?legal=1", response.getRedirectedUrl());
        assertEquals(0, accountCount(OAUTH_EMAIL));
        String setCookie = response.getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("HttpOnly"));
        var ticket = new Cookie("oauth_legal", setCookie.substring("oauth_legal=".length(), setCookie.indexOf(';')));
        mvc.perform(get("/api/account/legal/status").header("Authorization", "Bearer " + ticket.getValue()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/oauth-legal").cookie(ticket).contentType(MediaType.TEXT_PLAIN)
                .content(json.writeValueAsString(payload(V1, "ru", CONTENT))))
                .andExpect(result -> assertTrue(result.getResponse().getStatus() >= 400));
        assertEquals(0, accountCount(OAUTH_EMAIL));

        mvc.perform(post("/api/auth/oauth-legal").cookie(ticket).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload(V1, "ru", CONTENT))))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/auth/oauth-legal").cookie(ticket).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload(V1, "ru", CONTENT))))
                .andExpect(status().isConflict());

        var again = new MockHttpServletResponse();
        google.onAuthenticationSuccess(request, again, oauth(true));
        assertTrue(again.getRedirectedUrl().contains("/auth/callback?token="));
        assertEquals(1, accountCount(OAUTH_EMAIL));
        var unverified = new MockHttpServletResponse();
        google.onAuthenticationSuccess(request, unverified, oauth(false));
        assertEquals(403, unverified.getStatus());
    }

    @Test
    void guestProofDoesNotCreateAnAccountOrApplyToPublicRecipientPaths() throws Exception {
        var request = post("/api/guest/export/svg").contentType(MediaType.APPLICATION_JSON).content("{}");
        mvc.perform(request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        mvc.perform(post("/api/journeys").header("Authorization", "Bearer invalid-fixture")
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        var create = post("/api/journeys").contentType(MediaType.APPLICATION_JSON).content("{}");
        mvc.perform(create).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        mvc.perform(post("/api/journey-sites").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        mvc.perform(post("/api/journeys/Abc123Def456/responses").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(result -> assertFalse(result.getResponse().getContentAsString().contains("LEGAL_ACCEPTANCE_REQUIRED")));
        var accepted = mvc.perform(post("/api/legal/guest/acceptances")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload(V1, "ru", CONTENT))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String proof = json.readTree(accepted.getContentAsString()).get("proof").asText();
        mvc.perform(create.header("X-CoDoc-Guest-Legal", proof))
                .andExpect(result -> assertFalse(result.getResponse().getContentAsString().contains("LEGAL_ACCEPTANCE_REQUIRED")));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM user_legal_acceptances", Integer.class));
        mvc.perform(get("/api/account/legal/status").header("Authorization", "Bearer " + proof))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/public/workflows/nonexistent").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(result -> assertFalse(result.getResponse().getContentAsString().contains("LEGAL_ACCEPTANCE_REQUIRED")));

        insert(V2, "TERMS_OF_USE", "2.0", "ru", "# Changed edition\n", "PUBLISHED", LATER, true);
        mvc.perform(request.header("X-CoDoc-Guest-Legal", proof))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LEGAL_VERSION_CHANGED"));
    }

    @Test
    void secondaryGuestAuthorRoutesAndProofStatusRespectTheCurrentEdition() throws Exception {
        for (String route : java.util.List.of("/api/journeys/media", "/api/journeys/media/background",
                "/api/journeys/routes", "/api/journeys/poetry", "/api/journeys/Abc123Def456/album/invitation")) {
            mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON).content("{\"accepted\":true}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        }
        var reorder = put("/api/journeys/Abc123Def456/album/order")
                .contentType(MediaType.APPLICATION_JSON).content("{\"revision\":0,\"ids\":[]}");
        mvc.perform(reorder).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));

        String publication = "/api/journeys/Abc123Def456";
        mvc.perform(post(publication + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"RESTORE\"}"))
                .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        for (String action : java.util.List.of("REVOKE", "RESET_USAGE")) {
            mvc.perform(post(publication + "/status").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("action", action))))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get(publication + "/pdf")).andExpect(status().isNotFound());
        mvc.perform(post(publication + "/album/photos").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(result -> assertFalse(result.getResponse().getContentAsString().contains("LEGAL_ACCEPTANCE_REQUIRED")));

        String statusPath = "/api/legal/guest/status";
        mvc.perform(get(statusPath).header("X-CoDoc-Guest-Legal", "invalid-proof"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));
        var issued = mvc.perform(post("/api/legal/guest/acceptances").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload(V1, "ru", CONTENT))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String proof = json.readTree(issued.getContentAsString()).get("proof").asText();
        mvc.perform(get(statusPath).header("X-CoDoc-Guest-Legal", proof))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(reorder.header("X-CoDoc-Guest-Legal", proof)).andExpect(status().isNotFound());
        mvc.perform(post(publication + "/status").header("X-CoDoc-Guest-Legal", proof)
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"RESTORE\"}"))
                .andExpect(status().isNotFound());
        insert(V2, "TERMS_OF_USE", "2.0", "ru", "# Changed edition\n", "PUBLISHED", LATER, true);
        mvc.perform(get(statusPath).header("X-CoDoc-Guest-Legal", proof))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LEGAL_VERSION_CHANGED"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM user_legal_acceptances", Integer.class));
    }

    @Test
    void acceptanceWaitsForPublicationAndRejectsAnEditionThatChanged() throws Exception {
        String digest = hash(CONTENT);
        String replacement = "# Replacement\n";
        String replacementHash = hash(replacement);
        try (var pool = new ClosingExecutor()) {
            var locked = new CountDownLatch(1);
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var publication = pool.executor.submit(() -> transactions.executeWithoutResult(transaction -> {
                db.queryForObject("SELECT id FROM legal_publication_lock WHERE id=1 FOR UPDATE", Integer.class);
                locked.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out");
                } catch (InterruptedException error) { throw new IllegalStateException(error); }
                db.update("""
                        INSERT INTO legal_document_versions
                        (id, document_type, version, locale, content_hash, content, status,
                         published_at, effective_at, requires_acceptance, approval_reference)
                        VALUES (?, 'TERMS_OF_USE', '2.0', 'ru', ?, ?, 'PUBLISHED', ?, ?, TRUE, 'TEST')
                        """, V2, replacementHash, replacement, LATER, LATER);
            }));
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            var acceptance = pool.executor.submit(() -> {
                started.countDown();
                assertEquals("LEGAL_VERSION_CHANGED", assertThrows(LegalException.class,
                        () -> legal.accept("fixture-account", new Presentation(V1, "ru", digest), Channel.ACCOUNT)).code());
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            release.countDown();
            publication.get(5, TimeUnit.SECONDS);
            acceptance.get(5, TimeUnit.SECONDS);
        }
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM user_legal_acceptances", Integer.class));
    }

    private static final class ClosingExecutor implements AutoCloseable {
        private final java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(2);
        @Override public void close() { executor.shutdownNow(); }
    }

    private int accountCount(String email) {
        return db.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
    }

    private void insert(String id, String type, String version, String locale, String content,
            String status, OffsetDateTime date, boolean required) throws Exception {
        db.update("""
                INSERT INTO legal_document_versions
                (id, document_type, version, locale, content_hash, content, status, published_at,
                 effective_at, requires_acceptance, approval_reference)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, type, version, locale, hash(content), content, status, date, date, required, "SYNTHETIC");
    }

    private String registration(Map<String, String> presentation) throws Exception {
        var body = new java.util.HashMap<String, Object>(Map.of(
                "email", REGISTER_EMAIL, "password", "synthetic-password", "name", "Synthetic"));
        if (presentation != null) body.put("legalAcceptance", presentation);
        return json.writeValueAsString(body);
    }

    private static Map<String, String> payload(String id, String locale, String content) throws Exception {
        return Map.of("id", id, "locale", locale, "contentHash", hash(content));
    }

    private static String hash(String content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static UsernamePasswordAuthenticationToken oauth(boolean verified) {
        var now = java.time.Instant.now();
        var id = new OidcIdToken("synthetic-oauth-token", now, now.plusSeconds(60),
                Map.of("sub", "synthetic-provider-subject", "email", OAUTH_EMAIL,
                       "email_verified", verified, "name", "Synthetic"));
        var roles = java.util.List.of(new SimpleGrantedAuthority("ROLE_USER"));
        return new UsernamePasswordAuthenticationToken(new DefaultOidcUser(roles, id), null, roles);
    }
}
