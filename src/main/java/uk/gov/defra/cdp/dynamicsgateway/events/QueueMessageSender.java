package uk.gov.defra.cdp.dynamicsgateway.events;

import static uk.gov.defra.cdp.dynamicsgateway.notification.NotificationLogFields.withNotification;

import com.azure.messaging.servicebus.ServiceBusException;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsNonRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;
import uk.gov.defra.cdp.dynamicsgateway.metrics.ExternalCall;
import uk.gov.defra.cdp.dynamicsgateway.metrics.ExternalCallRecorder;

/**
 * Forwards events to Azure Service Bus (ASB), classifying send failures as
 * {@link SqsRetryableException} (transient {@link ServiceBusException}, or a sender-disposed
 * {@link IllegalStateException}) or {@link SqsNonRetryableException} (non-transient
 * {@link ServiceBusException}, or an unexpected error).
 *
 * <p>The aggregate ID is not validated here. Every send is measured as
 * {@code azure-service-bus}/{@code send-message}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueueMessageSender {

    private static final String ASB_MESSAGE_ID_FIELD = "asbMessageId";

    private final ServiceBusSenderClient senderClient;
    private final ExternalCallRecorder externalCallRecorder;

    /**
     * Send a pre-serialised message to ASB on the given session, generating a fresh ASB messageId.
     *
     * @param messageBody the event payload as a JSON string
     * @param aggregateId the notification's aggregate ID, sent as the ASB session ID
     * @throws SqsRetryableException if the failure is transient and worth retrying
     * @throws SqsNonRetryableException if the failure is permanent and retrying will not help
     */
    public void publish(String messageBody, String aggregateId) {
        publish(messageBody, aggregateId, null);
    }

    /**
     * Send a pre-serialised message to ASB on the given session.
     *
     * @param messageBody the event payload as a JSON string
     * @param aggregateId the notification's aggregate ID, sent as the ASB session ID
     * @param messageId   the ASB messageId; a fresh UUID when null or blank
     * @throws SqsRetryableException if the failure is transient and worth retrying
     * @throws SqsNonRetryableException if the failure is permanent and retrying will not help
     */
    public void publish(String messageBody, String aggregateId, String messageId) {
        if (messageBody == null) {
            throw new SqsNonRetryableException("messageBody must not be null");
        }
        String resolvedMessageId = (messageId != null && !messageId.isBlank())
            ? messageId
            : UUID.randomUUID().toString();
        ServiceBusMessage message = new ServiceBusMessage(messageBody)
            .setMessageId(resolvedMessageId)
            .setContentType("application/json")
            .setSessionId(aggregateId);

        try {
            externalCallRecorder.measure(
                ExternalCall.SERVICE_BUS_SEND_MESSAGE, () -> senderClient.sendMessage(message));
            LogFields.withTenantMessage(
                    withNotification(log.atInfo(), aggregateId),
                    NamedValuesText.of(ASB_MESSAGE_ID_FIELD, resolvedMessageId))
                .log("Event forwarded to Azure Service Bus");
        } catch (ServiceBusException e) {
            classifyAndThrow(e, resolvedMessageId, aggregateId);
        } catch (IllegalStateException e) {
            LogFields.withTenantMessage(
                    withNotification(log.atWarn(), aggregateId),
                    NamedValuesText.of(ASB_MESSAGE_ID_FIELD, resolvedMessageId))
                .setCause(e)
                .log("ASB sender in illegal state, retryable");
            throw new SqsRetryableException("ASB sender disposed", e);
        } catch (Exception e) {
            LogFields.withTenantMessage(
                    withNotification(log.atWarn(), aggregateId),
                    NamedValuesText.of(ASB_MESSAGE_ID_FIELD, resolvedMessageId))
                .setCause(e)
                .log("Unexpected error sending to ASB, non-retryable");
            throw new SqsNonRetryableException("Unexpected ASB send failure", e);
        }
    }

    private void classifyAndThrow(ServiceBusException e, String asbMessageId, String aggregateId) {
        if (e.isTransient()) {
            LogFields.withTenantMessage(
                    withNotification(log.atWarn(), aggregateId),
                    NamedValuesText.of(ASB_MESSAGE_ID_FIELD, asbMessageId))
                .addKeyValue(LogFields.EVENT_REASON, String.valueOf(e.getReason()))
                .setCause(e)
                .log("Transient ASB error, retryable");
            throw new SqsRetryableException("Transient ASB send failure", e);
        }
        LogFields.withTenantMessage(
                withNotification(log.atWarn(), aggregateId),
                NamedValuesText.of(ASB_MESSAGE_ID_FIELD, asbMessageId))
            .addKeyValue(LogFields.EVENT_REASON, String.valueOf(e.getReason()))
            .setCause(e)
            .log("Non-transient ASB error, non-retryable");
        throw new SqsNonRetryableException("Non-transient ASB send failure", e);
    }
}
