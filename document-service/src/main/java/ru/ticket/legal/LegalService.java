package ru.ticket.legal;

import static ru.ticket.legal.LegalModels.Type.TERMS_OF_USE;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ticket.legal.LegalModels.*;

@Service
public class LegalService {
    private final LegalStore store;
    private final Mode mode;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    LegalService(LegalStore store, @Value("${app.legal.mode:DRAFT}") Mode mode) {
        this(store, mode, Clock.systemUTC());
    }

    LegalService(LegalStore store, Mode mode, Clock clock) {
        this.store = store;
        this.mode = mode;
        this.clock = clock;
    }

    public boolean requiredForNewAccounts() { return mode == Mode.ACCEPTANCE_REQUIRED; }

    public Mode publicMode() {
        if (mode == Mode.DRAFT) throw LegalException.notPublished();
        return mode;
    }

    public List<Version> currentDocuments(String locale) {
        publicMode();
        Instant now = clock.instant();
        return Arrays.stream(Type.values())
                .map(type -> current(type, locale, now)).flatMap(Optional::stream)
                .map(Document::version).toList();
    }

    public Document document(Type type, String locale) {
        publicMode();
        return current(type, locale, clock.instant()).orElseThrow(LegalException::notPublished);
    }

    public Document document(Type type, String version, String locale, boolean exact) {
        publicMode();
        var published = store.byVersion(type, version, clock.instant());
        if (exact) {
            return published.stream().filter(doc -> doc.version().locale().equals(locale))
                    .findFirst().map(LegalStore::verified).orElseThrow(LegalException::notPublished);
        }
        return selected(published, locale).orElseThrow(LegalException::notPublished);
    }

    public AccountStatus status(String userId, String locale) {
        publicMode();
        var terms = current(TERMS_OF_USE, locale, clock.instant()).map(Document::version).orElse(null);
        return new AccountStatus(terms, terms == null ? null : previous(userId, terms).orElse(null));
    }

    public List<Acceptance> history(String userId) {
        publicMode();
        return store.history(userId);
    }

    @Transactional
    public AccountStatus accept(String userId, Presentation presentation, Channel channel) {
        publicMode();
        if (presentation == null) throw LegalException.required();

        store.lockPublication();
        Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Version terms = verify(presentation, now);
        Optional<Acceptance> existing = previous(userId, terms);
        if (existing.isPresent()) return new AccountStatus(terms, existing.get());
        store.accept(userId, terms, channel, now);
        return new AccountStatus(terms, new Acceptance(terms, now, channel));
    }

    public void verifyGuestPresentation(Presentation presented) {
        publicMode();
        verify(presented, clock.instant());
    }

    private Version verify(Presentation presentation, Instant now) {
        Version terms = current(TERMS_OF_USE, presentation.locale(), now).map(Document::version)
                .filter(Version::requiresAcceptance).orElseThrow(LegalException::unavailable);
        if (!terms.id().equals(presentation.id()) || !terms.locale().equals(presentation.locale())
                || !terms.contentHash().equals(presentation.contentHash())) {
            throw LegalException.changed();
        }

        return terms;
    }

    private Optional<Acceptance> previous(String userId, Version terms) {
        return store.history(userId).stream()
                .filter(event -> event.version().type() == terms.type()
                        && event.version().version().equals(terms.version()))
                .findFirst();
    }

    private Optional<Document> current(Type type, String locale, Instant now) {
        return selected(store.effective(type, now), locale);
    }

    private static Optional<Document> selected(List<Document> documents, String locale) {
        return documents.stream().filter(doc -> Objects.equals(doc.version().locale(), locale)).findFirst()
                .or(() -> documents.stream().filter(doc -> doc.version().locale().equals("ru")).findFirst())
                .or(() -> documents.stream().findFirst()).map(LegalStore::verified);
    }
}
