package uk.gov.defra.cdp.dynamicsgateway.events;

import static uk.gov.defra.cdp.dynamicsgateway.notification.NotificationLogFields.withNotification;

import io.micrometer.core.annotation.Timed;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/events")
public class EventsSendController {

    private final QueueMessageSender queueMessageSender;
    private final JsonMapper jsonMapper;

    @Timed("controller.publishEvent.time")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void publishEvent(@RequestBody JsonNode body) {
        String aggregateId = body.path("aggregateId").asString(null);
        if (aggregateId == null || aggregateId.isBlank()) {
            throw new IllegalArgumentException("aggregateId is required");
        }

        withNotification(log.atInfo(), aggregateId)
            .log("Received event for forwarding to Azure Service Bus");
        try {
            queueMessageSender.publish(jsonMapper.writeValueAsString(body), aggregateId);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Request body is not serializable", e);
        }
    }
}
