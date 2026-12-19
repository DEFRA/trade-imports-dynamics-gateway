package uk.gov.defra.cdp.dynamicsgateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

/**
 * Guards the mutating endpoints under {@code /dlq/notifications} (replay-all and delete-all, both
 * via {@code POST}). The {@value #HEADER_NAME} header must equal {@code admin.secret}, compared in
 * constant time; the read-only list ({@code GET}) is left open. A refused request gets a bare
 * {@code 401} with no body, and one warn line naming the reason: the secret is not configured, the
 * header is absent, or the header does not match.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@Slf4j
public class AdminSecretFilter extends OncePerRequestFilter {

    private static final String HEADER_NAME = "Trade-Imports-Animals-Admin-Secret";
    private static final String GUARDED_PATH = "/dlq/notifications";

    private final String adminSecret;

    public AdminSecretFilter(@Value("${admin.secret}") String adminSecret) {
        this.adminSecret = adminSecret;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws IOException, ServletException {
        String providedSecret = request.getHeader(HEADER_NAME);

        if (adminSecret.isBlank()) {
            refuse(response, "admin-secret-not-configured");
            return;
        }
        if (providedSecret == null) {
            refuse(response, "admin-secret-header-absent");
            return;
        }
        if (!MessageDigest.isEqual(
                adminSecret.getBytes(StandardCharsets.UTF_8),
                providedSecret.getBytes(StandardCharsets.UTF_8))) {
            refuse(response, "admin-secret-mismatch");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void refuse(HttpServletResponse response, String reason) {
        log.atWarn().addKeyValue(LogFields.EVENT_REASON, reason).log("Refused privileged request");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        boolean mutating = "POST".equalsIgnoreCase(request.getMethod());
        return !(mutating && request.getRequestURI().startsWith(GUARDED_PATH));
    }
}
