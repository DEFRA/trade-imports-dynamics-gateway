package uk.gov.defra.cdp.dynamicsgateway.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.ServiceBusFailures.transientSendFailure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.GlobalExceptionHandler;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.QueueMessageSenders;

@WebMvcTest(EventsSendController.class)
@Import({
    GlobalExceptionHandler.class,
    EventsSendControllerTest.QueueMessageSenderConfiguration.class
})
class EventsSendControllerTest {

    private static final String AGGREGATE_ID = "Imports.Notification.GBN-AG.GBN-AG-26-001";

    @TestConfiguration
    static class QueueMessageSenderConfiguration {
        @Bean
        QueueMessageSender queueMessageSender(ServiceBusSenderClient senderClient) {
            return QueueMessageSenders.over(senderClient);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ServiceBusSenderClient senderClient;

    @Test
    void post_returnsAcceptedAndForwardsTheBodyWithTheAggregateIdAsSession_forValidJson() throws Exception {
        assertAcceptedAndForwarded("{\"aggregateId\":\"" + AGGREGATE_ID + "\",\"key\":\"value\"}");
    }

    @Test
    void post_returnsAcceptedAndForwardsTheBodyWithTheAggregateIdAsSession_forNestedJson() throws Exception {
        assertAcceptedAndForwarded("{\"eventType\":\"NotificationSubmitted\",\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"data\":{\"id\":\"123\"}}");
    }

    private void assertAcceptedAndForwarded(String body) throws Exception {
        ArgumentCaptor<ServiceBusMessage> sent = ArgumentCaptor.forClass(ServiceBusMessage.class);

        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isAccepted());

        verify(senderClient).sendMessage(sent.capture());
        assertThat(sent.getValue().getBody()).hasToString(body);
        assertThat(sent.getValue().getSessionId()).isEqualTo(AGGREGATE_ID);
    }

    @Test
    void post_logsTheReceivedLineWithTheBareReference() {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(EventsSendController.class, () ->
            mockMvc.perform(post("/events")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"aggregateId\":\"" + AGGREGATE_ID + "\"}"))
                .andExpect(status().isAccepted()));

        CapturedLogs.assertOneLineWithFields(
            lines,
            Level.INFO,
            "Received event for forwarding to Azure Service Bus",
            Map.of("event.reference", "GBN-AG-26-001"));
    }

    @Test
    void post_returnsTheBadRequestProblemCarryingTheTraceId_forMissingBody() throws Exception {
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .header("x-cdp-request-id", "trace-400"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("""
                {
                  "type": "/problems/bad-request",
                  "title": "Bad Request",
                  "status": 400,
                  "detail": "Request body is missing or not valid JSON",
                  "instance": "/events",
                  "traceId": "trace-400"
                }
                """, JsonCompareMode.STRICT));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsTheBadRequestProblem_forMalformedJson() throws Exception {
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{invalid json"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json(
                badRequestProblem("Request body is missing or not valid JSON"), JsonCompareMode.STRICT));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsTheBadRequestProblem_whenAggregateIdIsMissing() throws Exception {
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventType\":\"NotificationSubmitted\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json(badRequestProblem("Request parameter is invalid"), JsonCompareMode.STRICT));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsTheBadRequestProblem_whenAggregateIdIsBlank() throws Exception {
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"aggregateId\":\"  \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json(badRequestProblem("Request parameter is invalid"), JsonCompareMode.STRICT));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsTheUnsupportedMediaTypeProblem_forPlainText() throws Exception {
        mockMvc.perform(post("/events")
                .contentType(MediaType.TEXT_PLAIN)
                .content("not json"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(content().json("""
                {
                  "type": "/problems/unsupported-media-type",
                  "title": "Unsupported Media Type",
                  "status": 415,
                  "detail": "Content type is not supported",
                  "instance": "/events"
                }
                """, JsonCompareMode.STRICT));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsTheUpstreamErrorProblem_whenServiceBusSendFails() throws Exception {
        doThrow(transientSendFailure())
            .when(senderClient).sendMessage(any(ServiceBusMessage.class));

        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"aggregateId\":\"" + AGGREGATE_ID + "\"}"))
            .andExpect(status().isBadGateway())
            .andExpect(content().json("""
                {
                  "type": "/problems/upstream-error",
                  "title": "Upstream Service Error",
                  "status": 502,
                  "detail": "Failed to forward event to Azure Service Bus",
                  "instance": "/events"
                }
                """, JsonCompareMode.STRICT));
    }

    private static String badRequestProblem(String detail) {
        return """
            {
              "type": "/problems/bad-request",
              "title": "Bad Request",
              "status": 400,
              "detail": "%s",
              "instance": "/events"
            }
            """.formatted(detail);
    }
}
