package ru.ticket.legal;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.ticket.auth.security.UserIdPrincipal;
import ru.ticket.legal.LegalModels.*;

@RestController
public class LegalController {
    private final LegalService legal;

    public LegalController(LegalService legal) { this.legal = legal; }

    @GetMapping("/api/legal/config")
    public ResponseEntity<Map<String, Mode>> config() {
        return noStore(Map.of("mode", legal.publicMode()));
    }

    @GetMapping("/api/legal/documents")
    public ResponseEntity<List<Version>> documents(@RequestParam(defaultValue = "ru") String locale) {
        return noStore(legal.currentDocuments(locale));
    }

    @GetMapping("/api/legal/documents/{type}")
    public ResponseEntity<Document> document(@PathVariable Type type,
            @RequestParam(defaultValue = "ru") String locale) {
        return noStore(legal.document(type, locale));
    }

    @GetMapping("/api/legal/documents/{type}/versions/{version}")
    public ResponseEntity<Document> historical(@PathVariable Type type, @PathVariable String version,
            @RequestParam(defaultValue = "ru") String locale,
            @RequestParam(defaultValue = "false") boolean exact) {
        return noStore(legal.document(type, version, locale, exact));
    }

    @GetMapping("/api/account/legal/status")
    public ResponseEntity<AccountStatus> status(@AuthenticationPrincipal UserIdPrincipal principal,
            @RequestParam(defaultValue = "ru") String locale) {
        return noStore(legal.status(principal.userId(), locale));
    }

    @GetMapping("/api/account/legal/acceptances")
    public ResponseEntity<List<Acceptance>> history(@AuthenticationPrincipal UserIdPrincipal principal) {
        return noStore(legal.history(principal.userId()));
    }

    @PostMapping(path = "/api/account/legal/acceptances", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AccountStatus> accept(@AuthenticationPrincipal UserIdPrincipal principal,
            @Valid @RequestBody Presentation presentation) {
        return noStore(legal.accept(principal.userId(), presentation, Channel.ACCOUNT));
    }

    private static <T> ResponseEntity<T> noStore(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
