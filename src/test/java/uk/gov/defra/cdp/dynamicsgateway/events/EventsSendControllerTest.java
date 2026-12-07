package uk.gov.defra.cdp.dynamicsgateway.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.ServiceBusFailures.transientSendFailure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import org.springframework.test.web.servlet.MockMvc;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.GlobalExceptionHandler;
import uk.gov.defra.cdp.dynamicsgateway.metrics.ExternalCallRecorder;
import uk.gov.defra.cdp.dynamicsgateway.metrics.LastCallOutcomes;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs;

@WebMvcTest(EventsSendController.class)
@Import({
    GlobalExceptionHandler.class,
    QueueMessageSender.class,
    ExternalCallRecorder.class,
    LastCallOutcomes.class,
    EventsSendControllerTest.MeterRegistryConfiguration.class
})
class EventsSendControllerTest {

    private static final String AGGREGATE_ID = "Imports.Notification.GBN-AG.GBN-AG-26-001";

    @TestConfiguration
    static class MeterRegistryConfiguration {
        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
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
    void post_logsTheReceivedLineWithTheBareReference() throws Exception {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(EventsSendController.class, () ->
            mockMvc.perform(post("/events")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"aggregateId\":\"" + AGGREGATE_ID + "\"}"))
                .andExpect(status().isAccepted()));

        ILoggingEvent line = CapturedLogs.assertOneLine(lines, Level.INFO, "Received event for forwarding to Azure Service Bus");
        assertThat(CapturedLogs.keyValues(line)).isEqualTo(Map.of("event.reference", "GBN-AG-26-001"));
    }

    @Test
    void post_returnsBadRequest_forMissingBody() throws Exception {
        // When & Then
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.detail").exists())
            .andExpect(jsonPath("$.type").value("/problems/bad-request"));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsBadRequest_forMalformedJson() throws Exception {
        // When & Then
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{invalid json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.detail").exists())
            .andExpect(jsonPath("$.type").value("/problems/bad-request"));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsBadRequest_whenAggregateIdIsMissing() throws Exception {
        // When & Then
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventType\":\"NotificationSubmitted\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.detail").value("Request parameter is invalid"));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsBadRequest_whenAggregateIdIsBlank() throws Exception {
        // When & Then
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"aggregateId\":\"  \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.detail").value("Request parameter is invalid"));

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsUnsupportedMediaType_forPlainText() throws Exception {
        // When & Then
        mockMvc.perform(post("/events")
                .contentType(MediaType.TEXT_PLAIN)
                .content("not json"))
            .andExpect(status().isUnsupportedMediaType());

        verifyNoInteractions(senderClient);
    }

    @Test
    void post_returnsBadGateway_whenServiceBusSendFails() throws Exception {
        // Given
        doThrow(transientSendFailure())
            .when(senderClient).sendMessage(any(ServiceBusMessage.class));

        // When & Then
        mockMvc.perform(post("/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"aggregateId\":\"" + AGGREGATE_ID + "\"}"))
            .andExpect(status().isBadGateway())
            .andExpect(jsonPath("$.detail").exists())
            .andExpect(jsonPath("$.type").value("/problems/upstream-error"));
    }
}
