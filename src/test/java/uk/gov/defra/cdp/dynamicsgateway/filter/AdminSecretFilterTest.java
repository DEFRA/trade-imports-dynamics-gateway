package uk.gov.defra.cdp.dynamicsgateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.keyValues;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminSecretFilterTest {

    private static final String HEADER_NAME = "Trade-Imports-Animals-Admin-Secret";
    private static final String SECRET = "s3cr3t";

    private final AdminSecretFilter filter = new AdminSecretFilter(SECRET);

    @Test
    void allowsGetList_withoutSecret() throws Exception {
        assertPassesThroughWithoutSecret("GET", "/dlq/notifications");
    }

    @Test
    void allowsNonDlqMutation_withoutSecret() throws Exception {
        assertPassesThroughWithoutSecret("POST", "/events");
    }

    private void assertPassesThroughWithoutSecret(String method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void allowsReplay_whenSecretMatches() throws Exception {
        MockHttpServletRequest request =
            replayRequest();
        request.addHeader(HEADER_NAME, SECRET);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        List<ILoggingEvent> lines =
            loggedBy(AdminSecretFilter.class, () -> filter.doFilter(request, response, chain));

        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(lines).isEmpty();
    }

    @Test
    void refusesReplay_whenTheHeaderIsAbsent() throws Exception {
        assertRefusedWithReason(filter, replayRequest(), "admin-secret-header-absent");
    }

    @Test
    void refusesReplay_whenTheSecretDoesNotMatch() throws Exception {
        MockHttpServletRequest request = replayRequest();
        request.addHeader(HEADER_NAME, "wrong");

        assertRefusedWithReason(filter, request, "admin-secret-mismatch");
    }

    @Test
    void refusesReplay_whenNoSecretIsConfigured() throws Exception {
        MockHttpServletRequest request = replayRequest();
        request.addHeader(HEADER_NAME, "anything");

        assertRefusedWithReason(new AdminSecretFilter(""), request, "admin-secret-not-configured");
    }

    private static MockHttpServletRequest replayRequest() {
        return new MockHttpServletRequest("POST", "/dlq/notifications/replay-all");
    }

    private static void assertRefusedWithReason(
        AdminSecretFilter filter, MockHttpServletRequest request, String reason) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        List<ILoggingEvent> lines =
            loggedBy(AdminSecretFilter.class, () -> filter.doFilter(request, response, chain));

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).isEmpty();
        ILoggingEvent line = assertOneLine(lines, Level.WARN, "Refused privileged request");
        assertThat(keyValues(line)).isEqualTo(Map.of("event.reason", reason));
    }
}
