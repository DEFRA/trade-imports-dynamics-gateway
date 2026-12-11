package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import com.azure.messaging.servicebus.ServiceBusSenderClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import uk.gov.defra.cdp.dynamicsgateway.events.QueueMessageSender;
import uk.gov.defra.cdp.dynamicsgateway.metrics.ExternalCallRecorder;
import uk.gov.defra.cdp.dynamicsgateway.metrics.LastCallOutcomes;

public final class QueueMessageSenders {

  private QueueMessageSenders() {}

  public static QueueMessageSender over(ServiceBusSenderClient senderClient) {
    return over(
        senderClient, new ExternalCallRecorder(new SimpleMeterRegistry(), new LastCallOutcomes()));
  }

  public static QueueMessageSender over(
      ServiceBusSenderClient senderClient, ExternalCallRecorder externalCallRecorder) {
    return new QueueMessageSender(senderClient, externalCallRecorder);
  }
}
