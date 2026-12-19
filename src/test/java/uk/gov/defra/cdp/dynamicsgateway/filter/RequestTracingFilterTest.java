package uk.gov.defra.cdp.dynamicsgateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

class RequestTracingFilterTest {

    private static final String TRACE_HEADER = "x-cdp-request-id";

    private final RequestTracingFilter filter = new RequestTracingFilter(TRACE_HEADER);

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void doFilter_shouldHoldTraceMethodAndPathInMdcDuringTheChain() throws Exception {
        MockHttpServletRequest request =
            new MockHttpServletRequest("POST", "/events");
        request.setServerName("gateway.example");
        request.setQueryString("secret=abc");
        request.addHeader(TRACE_HEADER, "trace-abc-123");

        Map<String, String> mdcDuringChain = mdcDuringChainFor(request);

        assertThat(mdcDuringChain)
            .isEqualTo(
                Map.of(
                    "trace.id", "trace-abc-123",
                    "http.request.method", "POST",
                    "url.path", "/events"));
    }

    @Test
    void doFilter_shouldClearTheMdc_afterTheChain() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/events");
        request.addHeader(TRACE_HEADER, "trace-abc-123");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(MDC.getCopyOfContextMap()).isNull();
    }

    @Test
    void doFilter_shouldHoldNoTraceId_whenTheHeaderIsBlank() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/notifications");
        request.addHeader(TRACE_HEADER, "   ");

        Map<String, String> mdcDuringChain = mdcDuringChainFor(request);

        assertThat(mdcDuringChain)
            .isEqualTo(Map.of("http.request.method", "GET", "url.path", "/notifications"));
    }

    private Map<String, String> mdcDuringChainFor(MockHttpServletRequest request) throws Exception {
        Map<String, String> mdcDuringChain = new HashMap<>();
        FilterChain chain = (req, res) -> mdcDuringChain.putAll(MDC.getCopyOfContextMap());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        return mdcDuringChain;
    }

    @Test
    void doFilter_shouldLogTheResponseStatusAsAnIntegerKeyValuePair_andNotInMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/notifications");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> ((MockHttpServletResponse) res).setStatus(202);

        List<ILoggingEvent> lines =
            loggedBy(
                RequestTracingFilter.class,
                Level.DEBUG,
                () -> filter.doFilter(request, response, chain));

        ILoggingEvent responseSent =
            assertOneLineWithFields(
                lines,
                Level.DEBUG,
                "Response sent",
                Map.of(LogFields.HTTP_RESPONSE_STATUS_CODE, 202));
        assertThat(responseSent.getMDCPropertyMap()).doesNotContainKey(LogFields.HTTP_RESPONSE_STATUS_CODE);
    }

    @Test
    void doFilter_shouldDelegateDirectly_whenTheRequestIsNotHttp() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        ServletRequest nonHttpRequest =
            new ServletRequestWrapper(new MockHttpServletRequest());

        filter.doFilter(nonHttpRequest, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(nonHttpRequest);
        assertThat(MDC.getCopyOfContextMap()).isNull();
    }
}
