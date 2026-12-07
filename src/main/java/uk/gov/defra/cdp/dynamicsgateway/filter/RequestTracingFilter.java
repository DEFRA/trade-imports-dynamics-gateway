package uk.gov.defra.cdp.dynamicsgateway.filter;

import static uk.gov.defra.cdp.dynamicsgateway.logging.TraceContext.MDC_TRACE_ID;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class RequestTracingFilter implements Filter {

    private final String traceIdHeaderName;

    public RequestTracingFilter(@Value("${cdp.tracing.header-name}") String traceIdHeaderName) {
        this.traceIdHeaderName = traceIdHeaderName;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
        throws IOException, ServletException {

        if (!(request instanceof HttpServletRequest httpRequest)) {
            chain.doFilter(request, response);
            return;
        }

        try {
            putTraceIdInMdc(httpRequest);
            MDC.put(LogFields.HTTP_REQUEST_METHOD, httpRequest.getMethod());
            MDC.put(LogFields.URL_PATH, httpRequest.getRequestURI());

            log.debug("Request received");

            chain.doFilter(request, response);

            if (response instanceof HttpServletResponse httpResponse) {
                log.atDebug()
                    .addKeyValue(LogFields.HTTP_RESPONSE_STATUS_CODE, httpResponse.getStatus())
                    .log("Response sent");
            }

        } finally {
            MDC.clear();
        }
    }

    private void putTraceIdInMdc(HttpServletRequest request) {
        String traceId = request.getHeader(traceIdHeaderName);
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(MDC_TRACE_ID, traceId);
        }
    }
}
