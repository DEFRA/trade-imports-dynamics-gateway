package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import io.awspring.cloud.sqs.listener.SqsHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import uk.gov.defra.cdp.dynamicsgateway.notification.OutboxEventFixtures;

public final class SqsMessages {

  private SqsMessages() {}

  public static Message<Object> groupedMessage() {
    return MessageBuilder.<Object>withPayload("test-body")
        .setHeader(
            SqsHeaders.MessageSystemAttributes.SQS_MESSAGE_GROUP_ID_HEADER,
            OutboxEventFixtures.DEFAULT_AGGREGATE_ID)
        .build();
  }
}
