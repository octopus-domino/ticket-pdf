package ru.ticket.auth.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;
import ru.ticket.legal.LegalException;

public class GuestLegalFilter extends OncePerRequestFilter {
    private final GuestLegalFlow flow;
    private final ObjectMapper json;

    GuestLegalFilter(GuestLegalFlow flow, ObjectMapper json) {
        this.flow = flow;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!flow.required()) return true;
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        String method = request.getMethod();
        if ("POST".equals(method) && path.startsWith("/api/guest/")) return false;
        boolean authorOperation = ("POST".equals(method) && switch (path) {
            case "/api/journeys", "/api/journey-sites", "/api/journeys/media", "/api/journeys/media/background",
                 "/api/journeys/routes", "/api/journeys/poetry" -> true;
            default -> path.matches("/api/journeys/[^/]+/album/invitation");
        }) || ("PUT".equals(method) && (path.matches("/api/(journeys|journey-sites)/[^/]+")
                || path.matches("/api/journeys/[^/]+/album/order")));
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return !authorOperation || (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof UserIdPrincipal);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && !authorization.isBlank()
                && !UrlPathHelper.defaultInstance.getPathWithinApplication(request).startsWith("/api/guest/")) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setHeader("Cache-Control", "no-store");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            json.writeValue(response.getOutputStream(), Map.of("error", "Unauthorized"));
            return;
        }

        try {
            flow.require(request.getHeader(GuestLegalFlow.PROOF_HEADER));
        } catch (LegalException error) {
            writeError(response, error);
            return;

        }
        chain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response, LegalException error) throws IOException {
        response.setStatus(error.status().value());
        response.setHeader("Cache-Control", "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), Map.of("code", error.code(), "error", error.getMessage()));
    }
}
