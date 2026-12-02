package ru.ticket.legal;

import org.springframework.http.HttpStatus;
import ru.ticket.common.ApiException;

public final class LegalException extends ApiException {
    private final String code;

    private LegalException(HttpStatus status, String code, String message) {
        super(status, message);
        this.code = code;
    }

    public String code() { return code; }

    public static LegalException unavailable() {
        return new LegalException(HttpStatus.SERVICE_UNAVAILABLE, "LEGAL_UNAVAILABLE",
                "Legal documents are temporarily unavailable");
    }

    public static LegalException notPublished() {
        return new LegalException(HttpStatus.NOT_FOUND, "LEGAL_NOT_PUBLISHED",
                "Legal document is not available");
    }

    public static LegalException changed() {
        return new LegalException(HttpStatus.CONFLICT, "LEGAL_VERSION_CHANGED",
                "Read and confirm the current terms");
    }

    public static LegalException required() {
        return new LegalException(HttpStatus.BAD_REQUEST, "LEGAL_ACCEPTANCE_REQUIRED",
                "Explicit acceptance of the current terms is required");
    }
}
