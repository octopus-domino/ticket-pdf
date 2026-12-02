package ru.ticket.auth.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import ru.ticket.auth.config.JwtProperties;
import ru.ticket.legal.LegalException;
import ru.ticket.legal.LegalModels.Presentation;
import ru.ticket.legal.LegalService;

class GuestProofLifetimeTest {
    private static final Instant ISSUED = Instant.parse("2026-12-02T10:00:00Z");
    private static final Presentation TERMS = new Presentation(
            "2fb8db00-f4a7-4142-a1a0-d9d2fa06eff1", "ru", "a".repeat(64));
    private final LegalService legal = mock(LegalService.class);

    @Test
    void guestProofExpiresAtEightHoursAndVerificationDoesNotExtendIt() {
        JwtService issuer = jwtAt(ISSUED);
        String proof = new GuestLegalFlow(legal, issuer).issue(TERMS);
        var claims = issuer.parse(proof);
        assertEquals(ISSUED, claims.getIssuedAt().toInstant());
        var expiration = ISSUED.plus(Duration.ofHours(8));
        assertEquals(expiration, claims.getExpiration().toInstant());
        new GuestLegalFlow(legal, jwtAt(expiration.minusMillis(1))).require(proof);
        assertThrows(LegalException.class, () -> new GuestLegalFlow(legal, jwtAt(expiration)).require(proof));
        assertThrows(LegalException.class, () -> new GuestLegalFlow(legal, jwtAt(expiration.plusSeconds(1))).require(proof));
        verify(legal, times(2)).verifyGuestPresentation(TERMS);
    }

    @Test
    void guestProofRejectsDifferentTokenKindAndChangedTerms() {
        JwtService jwt = jwtAt(ISSUED);
        var flow = new GuestLegalFlow(legal, jwt);
        String proof = flow.issue(TERMS);
        String otherKind = jwt.generateScopedToken("legal-oauth", TERMS.id(),
                TERMS.locale() + ":" + TERMS.contentHash(), Duration.ofHours(8));
        assertThrows(LegalException.class, () -> flow.require(otherKind));
        doThrow(LegalException.changed()).when(legal).verifyGuestPresentation(TERMS);
        assertEquals("LEGAL_VERSION_CHANGED", assertThrows(LegalException.class, () -> flow.require(proof)).code());
    }

    private static JwtService jwtAt(Instant instant) {
        var properties = new JwtProperties();
        properties.setSecret("synthetic-guest-proof-key-1234567890");
        return new JwtService(properties, Clock.fixed(instant, ZoneOffset.UTC));
    }
}
