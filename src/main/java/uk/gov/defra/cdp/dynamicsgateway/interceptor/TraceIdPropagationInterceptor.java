package uk.gov.defra.cdp.dynamicsgateway.interceptor;

import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

@Component
public class TraceIdPropagationInterceptor implements ClientHttpRequestInterceptor {

    private final String traceIdHeaderName;

    public TraceIdPropagationInterceptor(
        @Value("${cdp.tracing.header-name}") String traceIdHeaderName) {
        this.traceIdHeaderName = traceIdHeaderName;
    }

    @Override
    public ClientHttpResponse intercept(
        HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        String traceId = MDC.get(LogFields.TRACE_ID);
        if (traceId != null && !traceId.isBlank()) {
            request.getHeaders().set(traceIdHeaderName, traceId);
        }
        return execution.execute(request, body);
    }
}
