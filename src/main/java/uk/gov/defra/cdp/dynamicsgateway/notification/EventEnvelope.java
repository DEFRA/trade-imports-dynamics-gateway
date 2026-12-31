package uk.gov.defra.cdp.dynamicsgateway.notification;

import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class EventEnvelope {

    private EventEnvelope() {
    }

    static Optional<String> eventId(JsonMapper jsonMapper, String body)
            throws JacksonException {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        return eventId(jsonMapper.readTree(body));
    }

    static Optional<String> eventId(JsonNode body) {
        if (body == null) {
            return Optional.empty();
        }
        JsonNode eventId = body.path("eventId");
        if (eventId.isString() && !eventId.asString().isBlank()) {
            return Optional.of(eventId.asString());
        }
        return Optional.empty();
    }
}
