package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static uk.gov.defra.cdp.dynamicsgateway.notification.OutboxEventFixtures.DEFAULT_REFERENCE;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFieldsAndCause;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.SqsMessages.groupedMessage;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.springframework.messaging.Message;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import io.awspring.cloud.sqs.listener.AsyncAdapterBlockingExecutionFailedException;
import io.awspring.cloud.sqs.listener.ListenerExecutionFailedException;
import org.springframework.messaging.support.GenericMessage;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsNonRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsRetryableException;

class NotificationErrorHandlerTest {

    private NotificationErrorHandler handler;
    private MeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        handler = new NotificationErrorHandler(meterRegistry);
    }

    @Test
    void handle_shouldRethrow_whenSqsRetryableException() {
        SqsRetryableException retryable = new SqsRetryableException("transient", new RuntimeException("timeout"));
        var msg = message();

        assertThatThrownBy(() -> handler.handle(msg, retryable))
            .isInstanceOf(SqsRetryableException.class);
        assertThat(errorCount("retry")).isEqualTo(1.0);
    }

    @Test
    void handle_shouldReturn_whenSqsNonRetryableException() {
        SqsNonRetryableException nonRetryable = new SqsNonRetryableException("permanent", new RuntimeException("too large"));

        assertThatCode(() -> handler.handle(message(), nonRetryable))
            .doesNotThrowAnyException();
        assertThat(errorCount("discarded")).isEqualTo(1.0);
    }

    @Test
    void handle_shouldReturn_whenUnexpectedException() {
        RuntimeException unexpected = new RuntimeException("something unexpected");

        assertThatCode(() -> handler.handle(message(), unexpected))
            .doesNotThrowAnyException();
        assertThat(errorCount("discarded")).isEqualTo(1.0);
    }

    @Test
    void handle_shouldRethrow_whenRetryableWrappedInListenerExecutionFailedException() {
        SqsRetryableException retryable = new SqsRetryableException("transient", new RuntimeException("timeout"));
        ListenerExecutionFailedException wrapped =
            new ListenerExecutionFailedException("Listener failed", retryable, message());
        var msg = message();

        assertThatThrownBy(() -> handler.handle(msg, wrapped))
            .isInstanceOf(SqsRetryableException.class);
        assertThat(errorCount("retry")).isEqualTo(1.0);
    }

    @Test
    void handle_shouldReturn_whenNonRetryableWrappedInListenerExecutionFailedException() {
        SqsNonRetryableException nonRetryable = new SqsNonRetryableException("permanent", new RuntimeException());
        ListenerExecutionFailedException wrapped =
            new ListenerExecutionFailedException("Listener failed", nonRetryable, message());

        assertThatCode(() -> handler.handle(message(), wrapped))
            .doesNotThrowAnyException();
        assertThat(errorCount("discarded")).isEqualTo(1.0);
    }

    @Test
    void handle_shouldRethrow_whenRetryableWrappedInBlockingAdapterException() {
        SqsRetryableException retryable = new SqsRetryableException("transient", new RuntimeException("timeout"));
        ListenerExecutionFailedException listenerFailed =
            new ListenerExecutionFailedException("Listener failed", retryable, message());
        AsyncAdapterBlockingExecutionFailedException wrapped =
            new AsyncAdapterBlockingExecutionFailedException("Error executing action", listenerFailed);
        var msg = message();

        assertThatThrownBy(() -> handler.handle(msg, wrapped))
            .isInstanceOf(SqsRetryableException.class);
        assertThat(errorCount("retry")).isEqualTo(1.0);
    }

    @Test
    void handle_shouldLogOneWarnLineWithTheBareReferenceAndTheCause_whenRetrying() {
        SqsRetryableException retryable = new SqsRetryableException("transient", new RuntimeException("timeout"));
        Message<Object> msg = groupedMessage();

        List<ILoggingEvent> lines = loggedBy(NotificationErrorHandler.class,
            () -> assertThatThrownBy(() -> handler.handle(msg, retryable)).isInstanceOf(SqsRetryableException.class));

        assertOneLineWithFieldsAndCause(
            lines,
            Level.WARN,
            "Retryable error, message left for retry",
            Map.of(
                "event.reference", DEFAULT_REFERENCE,
                "tenant.message", "sqsMessageId " + msg.getHeaders().getId()),
            SqsRetryableException.class,
            "transient");
    }

    @Test
    void handle_shouldLogOneErrorLineWithTheBareReferenceAndTheCause_whenDiscarding() {
        SqsNonRetryableException nonRetryable = new SqsNonRetryableException("permanent", new RuntimeException("x"));
        Message<Object> msg = groupedMessage();

        List<ILoggingEvent> lines = loggedBy(NotificationErrorHandler.class, () -> handler.handle(msg, nonRetryable));

        assertOneLineWithFieldsAndCause(
            lines,
            Level.ERROR,
            "Non-retryable error, message will be deleted",
            Map.of(
                "event.reference", DEFAULT_REFERENCE,
                "tenant.message", "sqsMessageId " + msg.getHeaders().getId()),
            SqsNonRetryableException.class,
            "permanent");
    }

    @Test
    void handle_shouldLogTheClassifiedCause_whenTheNonRetryableExceptionIsWrapped() {
        SqsNonRetryableException nonRetryable = new SqsNonRetryableException("permanent", new RuntimeException("x"));
        CompletionException wrapped = new CompletionException(nonRetryable);
        Message<Object> msg = groupedMessage();

        List<ILoggingEvent> lines = loggedBy(NotificationErrorHandler.class, () -> handler.handle(msg, wrapped));

        assertOneLineWithFieldsAndCause(
            lines,
            Level.ERROR,
            "Non-retryable error, message will be deleted",
            Map.of(
                "event.reference", DEFAULT_REFERENCE,
                "tenant.message", "sqsMessageId " + msg.getHeaders().getId()),
            SqsNonRetryableException.class,
            "permanent");
    }

    @Test
    void handle_shouldLogTheOutcomeUnderTheCorrelationIdAsTraceId() {
        Message<Object> msg = new GenericMessage<>("test-body",
            Map.of(NotificationSqsListener.CORRELATION_ID_ATTRIBUTE, "correlation-1"));

        SqsNonRetryableException nonRetryable = new SqsNonRetryableException("permanent");

        List<ILoggingEvent> lines = loggedBy(NotificationErrorHandler.class, () -> handler.handle(msg, nonRetryable));

        assertThat(lines).singleElement()
            .satisfies(line -> assertThat(line.getMDCPropertyMap()).containsEntry("trace.id", "correlation-1"));
    }

    @Test
    void handle_shouldLogTheOutcomeUnderTheSqsMessageIdAsTraceId_whenThereIsNoCorrelationId() {
        Message<Object> msg = message();
        SqsRetryableException retryable = new SqsRetryableException("transient", new RuntimeException("timeout"));

        List<ILoggingEvent> lines = loggedBy(NotificationErrorHandler.class,
            () -> assertThatThrownBy(() -> handler.handle(msg, retryable)).isInstanceOf(SqsRetryableException.class));

        assertThat(lines).singleElement()
            .satisfies(line -> assertThat(line.getMDCPropertyMap())
                .containsEntry("trace.id", msg.getHeaders().getId().toString()));
    }

    private GenericMessage<Object> message() {
        return new GenericMessage<>("test-body");
    }

    private double errorCount(String action) {
        return meterRegistry.counter("notification.error", "action", action).count();
    }
}
