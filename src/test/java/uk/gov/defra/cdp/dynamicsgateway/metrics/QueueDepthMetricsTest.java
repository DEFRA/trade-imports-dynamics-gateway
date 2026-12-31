package uk.gov.defra.cdp.dynamicsgateway.metrics;

import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFieldsAndCause;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.DLQ_URL;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.defra.cdp.dynamicsgateway.configuration.NotificationSqsConfig;
import uk.gov.defra.cdp.dynamicsgateway.notification.DlqService;
import uk.gov.defra.cdp.dynamicsgateway.notification.NotificationQueueService;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs;

@ExtendWith(MockitoExtension.class)
class QueueDepthMetricsTest {

  @Mock private SqsAsyncClient sqsAsyncClient;

  @Test
  void queueDepthGauge_shouldLogOneWarnLineNamingTheQueueWithTheCause_whenTheDepthCannotBeRead() {
    new DlqSqsStubs(sqsAsyncClient)
        .stubGetCountFails(new IllegalStateException("queue unavailable"));
    NotificationSqsConfig config = DlqSqsStubs.sqsConfig(DLQ_URL);
    MeterRegistry registry = new SimpleMeterRegistry();
    new QueueDepthMetrics(
        registry,
        new NotificationQueueService(sqsAsyncClient, config),
        new DlqService(sqsAsyncClient, config, JsonMapper.builder().build()));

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
