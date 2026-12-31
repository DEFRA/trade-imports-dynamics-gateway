package uk.gov.defra.cdp.dynamicsgateway.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsNonRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.logging.ExceptionWithoutInput;
import uk.gov.defra.cdp.dynamicsgateway.notification.outbox.OutboxEvent;

@Component
@RequiredArgsConstructor
class PimsPayloadMapper {

    private final JsonMapper jsonMapper;
    private final PimsEventMapper pimsEventMapper;
    private final PimsEventMapperV2 pimsEventMapperV2;
    private final PimsEventMapperV3 pimsEventMapperV3;
    private final PimsEventMapperV4 pimsEventMapperV4;

    OutboxEvent parse(JsonNode body) {
        try {
            return jsonMapper.treeToValue(body, OutboxEvent.class);
        } catch (JacksonException e) {
            throw new SqsNonRetryableException(
                "Failed to map body to OutboxEvent", ExceptionWithoutInput.standingInFor(e));
        }
    }

    String mapToV1(OutboxEvent event) {
        return serialise(pimsEventMapper.map(event));
    }

    String mapToV2(OutboxEvent event) {
        return serialise(pimsEventMapperV2.map(event));
    }

    String mapToV3(OutboxEvent event) {
        return serialise(pimsEventMapperV3.map(event));
    }

    String mapToV4(OutboxEvent event) {
        return serialise(pimsEventMapperV4.map(event));
    }

    private String serialise(Object pimsEvent) {
        try {
            return jsonMapper.writeValueAsString(pimsEvent);
        } catch (JacksonException e) {
            throw new SqsNonRetryableException(
                "Failed to write PIMS payload as JSON", ExceptionWithoutInput.standingInFor(e));
        }
    }
}
