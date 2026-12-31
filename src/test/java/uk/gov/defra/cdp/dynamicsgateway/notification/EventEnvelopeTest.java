package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EventEnvelopeTest {

    private static final String EVENT_ID = "evt-99999999-8888-7777-6666-555555555555";
    private static final String AGGREGATE_ID = "Imports.Notification.GBN-AG.GBN-AG-26-001";

    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder().build();
    }

    @Test
    void eventId_shouldReturnValue_whenPresentAndTextual() throws JacksonException {
        // Given — an enveloped body carrying a textual eventId
        String body = "{\"eventId\":\"" + EVENT_ID + "\",\"aggregateId\":\"" + AGGREGATE_ID + "\"}";

        // When
        Optional<String> result = EventEnvelope.eventId(jsonMapper, body);

        // Then
        assertThat(result).contains(EVENT_ID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = {
            "{\"aggregateId\":\"" + AGGREGATE_ID + "\",\"eventType\":\"NotificationSubmitted\"}",
            "{\"eventId\":\"   \",\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{\"eventId\":12345,\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "{\"eventId\":{\"id\":\"" + EVENT_ID + "\"},\"aggregateId\":\"" + AGGREGATE_ID + "\"}",
            "   "
        })
    void eventId_shouldReturnEmpty_whenBodyHasNoUsableEventId(String body)
        throws JacksonException {
        assertThat(EventEnvelope.eventId(jsonMapper, body)).isEmpty();
    }

    @Test
    void eventId_shouldThrowTheParseFailure_whenTheBodyIsNotJson() {
        assertThatThrownBy(() -> EventEnvelope.eventId(jsonMapper, "{not valid json"))
            .isInstanceOf(StreamReadException.class);
    }

    @Test
    void eventId_fromNode_shouldReturnValue_whenPresentAndTextual() throws JacksonException {
        // Given — an already-parsed enveloped body carrying a textual eventId
        JsonNode body = jsonMapper.readTree(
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
        throws JacksonException {
        // Given — a null node, or a parsed node with no usable eventId
        JsonNode body = json == null ? null : jsonMapper.readTree(json);

        // When / Then
        assertThat(EventEnvelope.eventId(body)).isEmpty();
    }
}
