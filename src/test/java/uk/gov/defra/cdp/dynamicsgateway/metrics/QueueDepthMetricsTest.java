package uk.gov.defra.cdp.dynamicsgateway.metrics;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFieldsAndCause;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import uk.gov.defra.cdp.dynamicsgateway.configuration.NotificationSqsConfig;
import uk.gov.defra.cdp.dynamicsgateway.notification.DlqService;
import uk.gov.defra.cdp.dynamicsgateway.notification.NotificationQueueService;

@ExtendWith(MockitoExtension.class)
class QueueDepthMetricsTest {

  @Mock private SqsAsyncClient sqsAsyncClient;

  @Test
  @SuppressWarnings("unchecked")
  void queueDepthGauge_shouldLogOneWarnLineNamingTheQueueWithTheCause_whenTheDepthCannotBeRead() {
    when(sqsAsyncClient.getQueueAttributes(any(Consumer.class)))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("queue unavailable")));
    NotificationSqsConfig config =
        new NotificationSqsConfig(
            "http://localhost/notification",
            "http://localhost/notification-dlq",
            "arn:aws:sqs:eu-west-2:000000000000:notification-dlq",
            20,
            10);
    MeterRegistry registry = new SimpleMeterRegistry();
    new QueueDepthMetrics(
        registry,
        new NotificationQueueService(sqsAsyncClient, config),
        new DlqService(sqsAsyncClient, config, new ObjectMapper()));

    List<ILoggingEvent> lines =
        loggedBy(
            QueueDepthMetrics.class,
            () -> registry.get("sqs.queue.depth").tag("queue", "notification-dlq").gauge().value());

    assertOneLineWithFieldsAndCause(
        lines,
        Level.WARN,
        "Could not read the depth of queue",
        Map.of("tenant.message", "queue notification-dlq"),
        CompletionException.class,
        "java.lang.IllegalStateException: queue unavailable");
  }
}
