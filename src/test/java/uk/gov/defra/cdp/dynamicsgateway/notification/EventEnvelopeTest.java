package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.asWrittenByEcsEncoder;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertLogsStandInFor;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.keyValues;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class EventEnvelopeTest {

    private static final String EVENT_ID = "evt-99999999-8888-7777-6666-555555555555";
    private static final String AGGREGATE_ID = "Imports.Notification.GBN-AG.GBN-AG-26-001";
    private static final String DEDUPLICATION_ID = "dedup-11111111-2222-3333-4444-555555555555";

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
    }

    @Test
    void eventId_shouldReturnValue_whenPresentAndTextual() {
        // Given — an enveloped body carrying a textual eventId
        String body = "{\"eventId\":\"" + EVENT_ID + "\",\"aggregateId\":\"" + AGGREGATE_ID + "\"}";

        // When
        Optional<String> result =
            EventEnvelope.eventId(objectMapper, body, AGGREGATE_ID, DEDUPLICATION_ID);

        // Then
        assertThat(result).contains(EVENT_ID);
    }

    // Covers: absent field, blank value, non-textual (numeric/object) node,
    // malformed JSON (JsonProcessingException catch/log.warn fallback), and
    // null/blank body — every path where the String overload yields no eventId.
    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = {
            "{\"aggregateId\":\"" + AGGREGATE_ID + "\",\"eventType\":\"NotificationSubmitted\"}",
            "{\"eventId\":\"   \",\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{\"eventId\":12345,\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{\"eventId\":{\"id\":\"" + EVENT_ID + "\"},\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{not valid json",
            "   "
        })
    void eventId_shouldReturnEmpty_whenBodyHasNoUsableEventId(String body) {
        // When / Then
        assertThat(EventEnvelope.eventId(objectMapper, body, AGGREGATE_ID, DEDUPLICATION_ID))
            .isEmpty();
    }

    @Test
    void eventId_fromNode_shouldReturnValue_whenPresentAndTextual() throws JsonProcessingException {
        // Given — an already-parsed enveloped body carrying a textual eventId
        JsonNode body = objectMapper.readTree(
            "{\"eventId\":\"" + EVENT_ID + "\",\"aggregateId\":\"" + AGGREGATE_ID + "\"}");

        // When
        Optional<String> result = EventEnvelope.eventId(body);

        // Then
        assertThat(result).contains(EVENT_ID);
    }

    // Covers: absent field, blank value, non-textual (numeric/object) node, and
    // a null node — every path where the JsonNode overload yields no eventId.
    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = {
            "{\"aggregateId\":\"" + AGGREGATE_ID + "\",\"eventType\":\"NotificationSubmitted\"}",
            "{\"eventId\":\"   \",\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{\"eventId\":12345,\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{\"eventId\":{\"id\":\"" + EVENT_ID + "\"},\"aggregateId\":\"" + AGGREGATE_ID + "\"}"
        })
    void eventId_fromNode_shouldReturnEmpty_whenNodeHasNoUsableEventId(String json)
        throws JsonProcessingException {
        // Given — a null node, or a parsed node with no usable eventId
        JsonNode body = json == null ? null : objectMapper.readTree(json);

        // When / Then
        assertThat(EventEnvelope.eventId(body)).isEmpty();
    }

    @Test
    void eventId_shouldLogOneWarnLineHoldingNoPartOfTheBody_whenTheBodyIsNotJsonAndHoldsAName() {
        String bodyHoldingAName = "Alice Example, 1 High Street";

        List<ILoggingEvent> lines = loggedBy(EventEnvelope.class,
            () -> EventEnvelope.eventId(
                objectMapper, bodyHoldingAName, AGGREGATE_ID, DEDUPLICATION_ID));

        ILoggingEvent line =
            assertOneLine(lines, Level.WARN, "Could not parse body to read eventId");
        assertThat(keyValues(line))
            .isEqualTo(
                Map.of(
                    "event.reference", "GBN-AG-26-001",
                    "tenant.message", "deduplicationId " + DEDUPLICATION_ID));
        assertLogsStandInFor(line, JsonParseException.class);
        assertThat(asWrittenByEcsEncoder(line).toString())
            .doesNotContain("Alice")
            .doesNotContain("Example")
            .doesNotContain("High Street");
    }
}
