package ru.ticket.auth.security;

import io.jsonwebtoken.JwtException;
import java.time.Duration;
import org.springframework.stereotype.Service;
import ru.ticket.legal.LegalException;
import ru.ticket.legal.LegalModels.Presentation;
import ru.ticket.legal.LegalService;

@Service
public class GuestLegalFlow {
    public static final String PROOF_HEADER = "X-CoDoc-Guest-Legal";
    private static final String KIND = "legal-guest";
    private final LegalService legal;
    private final JwtService jwt;

    public GuestLegalFlow(LegalService legal, JwtService jwt) {
        this.legal = legal;
        this.jwt = jwt;
    }

    public String issue(Presentation presented) {
        legal.verifyGuestPresentation(presented);
        return jwt.generateScopedToken(KIND, presented.id(),
                presented.locale() + ":" + presented.contentHash(), Duration.ofHours(8));
    }

    public void require(String token) {
        if (token == null || token.length() > 2048) throw LegalException.required();

        try {
            var claims = jwt.parseGuestProof(token);
            if (!KIND.equals(claims.get("kind", String.class))) throw LegalException.required();
            String detailClaim = claims.get("detail", String.class);
            if (detailClaim == null) throw LegalException.required();
            String[] detail = detailClaim.split(":", 2);
            if (detail.length != 2) throw LegalException.required();
            legal.verifyGuestPresentation(new Presentation(claims.getSubject(), detail[0], detail[1]));
        } catch (JwtException | IllegalArgumentException exception) {
            throw LegalException.required();
        }
    }

    public boolean required() {
        return legal.requiredForNewAccounts();
    }
}
