package uk.gov.defra.cdp.dynamicsgateway.notification;

import static uk.gov.defra.cdp.dynamicsgateway.notification.NotificationLogFields.withNotification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import uk.gov.defra.cdp.dynamicsgateway.logging.ExceptionWithoutInput;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;

@Slf4j
final class EventEnvelope {

    private EventEnvelope() {
    }

    static Optional<String> eventId(
            ObjectMapper objectMapper, String body, String aggregateId, String deduplicationId) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            return eventId(objectMapper.readTree(body));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            LogFields.withTenantMessage(
                    withNotification(log.atWarn(), aggregateId),
                    NamedValuesText.of("deduplicationId", deduplicationId))
                .setCause(ExceptionWithoutInput.standingInFor(e))
                .log("Could not parse body to read eventId");
            return Optional.empty();
        }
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
