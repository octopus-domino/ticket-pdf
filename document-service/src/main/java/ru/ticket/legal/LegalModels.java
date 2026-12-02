package ru.ticket.legal;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;

public final class LegalModels {
    private LegalModels() {}

    public enum Mode { DRAFT, PUBLISHED, ACCEPTANCE_REQUIRED }
    public enum Type { TERMS_OF_USE, LICENSING_POLICY, PRIVACY_POLICY, SOFTWARE_LICENSE,
        COMMERCIAL_TERMS, THIRD_PARTY_NOTICES }
    public enum Channel { ACCOUNT, EMAIL_REGISTRATION, OAUTH_REGISTRATION }

    public record Presentation(
            @NotNull @Pattern(regexp = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") String id,
            @NotNull @Pattern(regexp = "[a-z]{2,3}(-[a-z0-9]{2,8})?") String locale,
            @NotNull @Pattern(regexp = "[0-9a-f]{64}") String contentHash) {}

    public record Version(String id, Type type, String version, String locale, String contentHash,
                          Instant publishedAt, Instant effectiveAt, boolean requiresAcceptance) {}

    public record Document(Version version, String content) {}

    public record Acceptance(Version version, Instant acceptedAt, Channel channel) {}

    public record AccountStatus(Version current, Acceptance acceptance) {}
}
