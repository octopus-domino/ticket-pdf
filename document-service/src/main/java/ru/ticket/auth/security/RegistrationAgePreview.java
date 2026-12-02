package ru.ticket.auth.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import ru.ticket.common.ApiException;
import ru.ticket.legal.LegalModels.Mode;

/** Rehearse registration with synthetic accounts, without storing age data. */
@Component
public class RegistrationAgePreview {
    public static final String HEADER = "X-CoDoc-Registration-Age";

    private final boolean enabled;

    RegistrationAgePreview(Environment environment,
            @Value("${server.address:}") String address,
            @Value("${app.legal.mode:DRAFT}") Mode mode,
            @Value("${spring.datasource.url:}") String database) {
        enabled = environment.acceptsProfiles(Profiles.of("s32-age-preview"));
        if (enabled && (!"127.0.0.1".equals(address) || mode != Mode.DRAFT
                || !database.matches("jdbc:h2:mem:s32_age_preview(?:;DB_CLOSE_DELAY=-1)?")
                || environment.acceptsProfiles(Profiles.of("prod", "production")))) {
            throw new IllegalStateException("Registration age preview requires loopback, DRAFT and an in-memory fixture");
        }
    }

    public boolean enabled() {
        return enabled;
    }

    public void check(String category) {
        if (!enabled) return;
        if (category == null || !("ADULT".equals(category) || "AGE_14_17".equals(category)
                || "UNDER_14".equals(category))) {
            throw ApiException.badRequest("Choose an age category");
        }
        if (!"ADULT".equals(category)) {
            throw ApiException.forbidden("Independent registration for this category is unavailable");
        }
    }
}
