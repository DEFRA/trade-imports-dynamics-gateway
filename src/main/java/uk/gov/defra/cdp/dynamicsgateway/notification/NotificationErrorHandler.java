package uk.gov.defra.cdp.dynamicsgateway.notification;

import static uk.gov.defra.cdp.dynamicsgateway.notification.NotificationLogFields.SQS_MESSAGE_ID;
import static uk.gov.defra.cdp.dynamicsgateway.notification.NotificationLogFields.withNotification;

import io.awspring.cloud.sqs.listener.SqsHeaders;
import io.awspring.cloud.sqs.listener.errorhandler.ErrorHandler;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsNonRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;

@Slf4j
public class NotificationErrorHandler implements ErrorHandler<Object> {

    private final Counter retryCounter;
    private final Counter discardedCounter;

    public NotificationErrorHandler(MeterRegistry meterRegistry) {
        this.retryCounter = Counter.builder("notification.error")
            .tag("action", "retry")
            .description("Errors left for SQS retry (transient)")
            .register(meterRegistry);
        this.discardedCounter = Counter.builder("notification.error")
            .tag("action", "discarded")
            .description("Errors discarded as non-retryable (message deleted)")
            .register(meterRegistry);
    }

    @Override
    public void handle(Message<Object> message, Throwable t) {
        Throwable classified = findClassifiedCause(t);
        if (classified instanceof SqsRetryableException retryableException) {
            retryCounter.increment();
            LogFields.withTenantMessage(
                    withNotification(log.atWarn(), aggregateIdOf(message)),
                    NamedValuesText.of(SQS_MESSAGE_ID, sqsMessageIdOf(message)))
                .setCause(classified)
                .log("Retryable error, message left for retry");
            throw retryableException;
        }

        discardedCounter.increment();
        LogFields.withTenantMessage(
                withNotification(log.atError(), aggregateIdOf(message)),
                NamedValuesText.of(SQS_MESSAGE_ID, sqsMessageIdOf(message)))
            .setCause(classified)
            .log("Non-retryable error, message will be deleted");
    }

    private Throwable findClassifiedCause(Throwable t) {
        Throwable current = t;
        while (current != null) {
            if (current instanceof SqsRetryableException || current instanceof SqsNonRetryableException) {
                return current;
            }
            current = current.getCause();
        }
        return t;
    }

    private static String aggregateIdOf(Message<Object> message) {
        Object aggregateId =
            message.getHeaders().get(SqsHeaders.MessageSystemAttributes.SQS_MESSAGE_GROUP_ID_HEADER);
        return aggregateId == null ? null : aggregateId.toString();
    }

    private static UUID sqsMessageIdOf(Message<Object> message) {
        return message.getHeaders().getId();
    }
}
