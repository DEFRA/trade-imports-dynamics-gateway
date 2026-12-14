package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import com.azure.messaging.servicebus.ServiceBusSenderClient;
import uk.gov.defra.cdp.dynamicsgateway.events.QueueMessageSender;

public final class QueueMessageSenders {

  private QueueMessageSenders() {}

  public static QueueMessageSender over(ServiceBusSenderClient senderClient) {
    return new QueueMessageSender(senderClient, ExternalCallRecorders.discarding());
  }
}
