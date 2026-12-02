package ru.ticket.auth.controller;

import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ru.ticket.auth.security.GuestLegalFlow;
import ru.ticket.legal.LegalException;
import ru.ticket.legal.LegalModels.Presentation;

@RestController
public class GuestLegalController {
    private final GuestLegalFlow flow;

    public GuestLegalController(GuestLegalFlow flow) { this.flow = flow; }

    @GetMapping("/api/legal/guest/status")
    public ResponseEntity<Void> status(
            @RequestHeader(value = GuestLegalFlow.PROOF_HEADER, required = false) String proof) {
        if (!flow.required()) throw LegalException.notPublished();
        flow.require(proof);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(path = "/api/legal/guest/acceptances", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> accept(@Valid @RequestBody Presentation presentation) {
        if (!flow.required()) throw LegalException.notPublished();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("proof", flow.issue(presentation)));
    }
}
