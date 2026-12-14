package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import com.azure.messaging.servicebus.ServiceBusSenderClient;
import uk.gov.defra.cdp.dynamicsgateway.events.QueueMessageSender;
import uk.gov.defra.cdp.dynamicsgateway.metrics.ExternalCallRecorder;

public final class QueueMessageSenders {

  private QueueMessageSenders() {}

  public static QueueMessageSender over(ServiceBusSenderClient senderClient) {
    return over(senderClient, ExternalCallRecorders.discarding());
  }

  public static QueueMessageSender over(
      ServiceBusSenderClient senderClient, ExternalCallRecorder externalCallRecorder) {
    return new QueueMessageSender(senderClient, externalCallRecorder);
  }
}
