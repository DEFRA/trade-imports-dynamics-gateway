package uk.gov.defra.cdp.dynamicsgateway.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;

final class EventEnvelope {

    private EventEnvelope() {
    }

    static Optional<String> eventId(ObjectMapper objectMapper, String body)
            throws JsonProcessingException {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        return eventId(objectMapper.readTree(body));
    }

    static Optional<String> eventId(JsonNode body) {
        if (body == null) {
            return Optional.empty();
        }
        JsonNode eventId = body.path("eventId");
        if (eventId.isTextual() && !eventId.asText().isBlank()) {
            return Optional.of(eventId.asText());
        }
        return Optional.empty();
    }
}
