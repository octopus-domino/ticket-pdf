package ru.ticket.auth.security;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ticket.auth.domain.Role;
import ru.ticket.auth.domain.User;
import ru.ticket.auth.dto.AuthDtos.AuthResponse;
import ru.ticket.auth.dto.AuthDtos.UserDto;
import ru.ticket.auth.repository.UserRepository;
import ru.ticket.common.ApiException;
import ru.ticket.legal.LegalModels.Channel;
import ru.ticket.legal.LegalModels.Presentation;
import ru.ticket.legal.LegalService;

@Service
public class OAuthLegalFlow {
    public static final String COOKIE = "oauth_legal";
    static final String TOKEN_KIND = "legal-oauth";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final LegalService legal;
    private final JwtService jwt;
    private final UserRepository users;
    private final boolean secure;
    private final RegistrationAgePreview agePreview;

    public OAuthLegalFlow(LegalService legal, JwtService jwt, UserRepository users,
            @Value("${app.cookie-secure:true}") boolean secure, RegistrationAgePreview agePreview) {
        this.legal = legal;
        this.jwt = jwt;
        this.users = users;
        this.secure = secure;
        this.agePreview = agePreview;
    }

    boolean requiredForNewAccounts() {
        return legal.requiredForNewAccounts();
    }

    boolean agePreviewEnabled() {
        return agePreview.enabled();
    }

    void begin(HttpServletResponse response, String email, String name) {
        String ticket = jwt.generateScopedToken(TOKEN_KIND, email, name, TTL);
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(ticket, TTL).toString());
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    }

    @Transactional
    public AuthResponse register(String ticket, Presentation presented, String ageCategory) {
        if ((!requiredForNewAccounts() && !agePreviewEnabled()) || ticket == null) throw invalidTicket();

        String email;
        String name;
        try {
            var claims = jwt.parse(ticket);
            if (!TOKEN_KIND.equals(claims.get("kind", String.class))) throw invalidTicket();
            email = claims.getSubject().toLowerCase(Locale.ROOT);
            name = claims.get("detail", String.class);
        } catch (JwtException | IllegalArgumentException error) {
            throw invalidTicket();
        }
        if (users.existsByEmailIgnoreCase(email)) {
            throw ApiException.conflict("Account already exists. Sign in again.");
        }

        agePreview.check(ageCategory);
        User user = users.save(new User(email, "OAUTH2_NO_PASSWORD", name, Role.USER));
        if (requiredForNewAccounts()) legal.accept(user.getId(), presented, Channel.OAUTH_REGISTRATION);
        return new AuthResponse(jwt.generateAccessToken(user), new UserDto(user.getId(), email, name));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secure).sameSite("Lax")
                .path("/api/auth").maxAge(maxAge).build();
    }

    private static ApiException invalidTicket() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Restart Google sign-in");
    }
}
