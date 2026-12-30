package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import java.util.EnumMap;
import java.util.Map;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

public final class FlociQueues {

  private FlociQueues() {}

  public static String createFifoQueue(SqsClient sqs, String name) {
    return createFifoQueue(sqs, name, Map.of());
  }

  public static String createFifoQueue(
      SqsClient sqs, String name, Map<QueueAttributeName, String> extraAttributes) {
    Map<QueueAttributeName, String> attributes =
        new EnumMap<>(
            Map.of(
                QueueAttributeName.FIFO_QUEUE, "true",
                QueueAttributeName.CONTENT_BASED_DEDUPLICATION, "false"));
    attributes.putAll(extraAttributes);
    return sqs.createQueue(queue -> queue.queueName(name).attributes(attributes)).queueUrl();
  }

  public static String queueArn(SqsClient sqs, String queueUrl) {
    return sqs.getQueueAttributes(
            attributes ->
                attributes.queueUrl(queueUrl).attributeNames(QueueAttributeName.QUEUE_ARN))
        .attributes()
        .get(QueueAttributeName.QUEUE_ARN);
  }
}
