package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityBatchRequest;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityBatchResponse;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.PurgeQueueInProgressException;
import software.amazon.awssdk.services.sqs.model.PurgeQueueRequest;
import software.amazon.awssdk.services.sqs.model.PurgeQueueResponse;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;
import software.amazon.awssdk.services.sqs.model.StartMessageMoveTaskRequest;
import software.amazon.awssdk.services.sqs.model.StartMessageMoveTaskResponse;
import uk.gov.defra.cdp.dynamicsgateway.configuration.NotificationSqsConfig;
import uk.gov.defra.cdp.dynamicsgateway.notification.OutboxEventFixtures;

public final class DlqSqsStubs {

  public static final String SOURCE_URL = "http://localhost:4566/000000000000/notifications.fifo";
  public static final String DLQ_URL =
      "http://localhost:4566/000000000000/notifications-deadletter.fifo";
  public static final String DLQ_ARN =
      "arn:aws:sqs:eu-west-2:332499610595:notifications-deadletter.fifo";
  public static final String GROUP_ID = OutboxEventFixtures.DEFAULT_AGGREGATE_ID;
  public static final ReceiveMessageResponse EMPTY = ReceiveMessageResponse.builder().build();

  private final SqsAsyncClient sqsAsyncClient;

  public DlqSqsStubs(SqsAsyncClient sqsAsyncClient) {
    this.sqsAsyncClient = sqsAsyncClient;
  }

  public static NotificationSqsConfig sqsConfig(String dlqUrl) {
    return new NotificationSqsConfig(SOURCE_URL, dlqUrl, DLQ_ARN, 20, 10);
  }

  public Message message(String dedupId, String body, int receiveCount, String receiptHandle) {
    return Message.builder()
        .body(body)
        .receiptHandle(receiptHandle)
        .attributes(Map.of(
            MessageSystemAttributeName.MESSAGE_GROUP_ID, GROUP_ID,
            MessageSystemAttributeName.MESSAGE_DEDUPLICATION_ID, dedupId,
            MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, String.valueOf(receiveCount)))
        .build();
  }

  public ReceiveMessageResponse batch(Message... messages) {
    return ReceiveMessageResponse.builder().messages(messages).build();
  }

  @SuppressWarnings("unchecked")
  public void stubReceive(ReceiveMessageResponse first, ReceiveMessageResponse... rest) {
    var stub = when(sqsAsyncClient.receiveMessage(any(Consumer.class)))
        .thenReturn(CompletableFuture.completedFuture(first));
    for (ReceiveMessageResponse response : rest) {
      stub = stub.thenReturn(CompletableFuture.completedFuture(response));
    }
  }

  @SuppressWarnings("unchecked")
  public void stubGetCount(String count) {
    when(sqsAsyncClient.getQueueAttributes(any(Consumer.class)))
        .thenReturn(CompletableFuture.completedFuture(GetQueueAttributesResponse.builder()
            .attributes(Map.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, count))
            .build()));
  }

  @SuppressWarnings("unchecked")
  public void stubGetCountFails(Throwable failure) {
    when(sqsAsyncClient.getQueueAttributes(any(Consumer.class)))
        .thenReturn(CompletableFuture.failedFuture(failure));
  }

  @SuppressWarnings("unchecked")
  public void stubChangeVisibilityBatch() {
    when(sqsAsyncClient.changeMessageVisibilityBatch(any(Consumer.class)))
        .thenReturn(CompletableFuture.completedFuture(
            ChangeMessageVisibilityBatchResponse.builder().build()));
  }

  @SuppressWarnings("unchecked")
  public void stubStartMoveTask() {
    when(sqsAsyncClient.startMessageMoveTask(any(Consumer.class)))
        .thenReturn(CompletableFuture.completedFuture(StartMessageMoveTaskResponse.builder().build()));
  }

  @SuppressWarnings("unchecked")
  public SqsException stubStartMoveTaskAlreadyRunning() {
    SqsException alreadyRunning = (SqsException) SqsException.builder()
        .message("A message move task is already in progress")
        .awsErrorDetails(AwsErrorDetails.builder()
            .errorCode("AWS.SimpleQueueService.MessageMoveTask.LimitExceeded")
            .build())
        .build();
    when(sqsAsyncClient.startMessageMoveTask(any(Consumer.class)))
        .thenReturn(CompletableFuture.failedFuture(alreadyRunning));
    return alreadyRunning;
  }

  @SuppressWarnings("unchecked")
  public void stubPurgeQueue() {
    when(sqsAsyncClient.purgeQueue(any(Consumer.class)))
        .thenReturn(CompletableFuture.completedFuture(PurgeQueueResponse.builder().build()));
  }

  @SuppressWarnings("unchecked")
  public PurgeQueueInProgressException stubPurgeQueueAlreadyInProgress() {
    PurgeQueueInProgressException alreadyPurging = PurgeQueueInProgressException.builder()
        .message("Purge already in progress")
        .build();
    when(sqsAsyncClient.purgeQueue(any(Consumer.class)))
        .thenReturn(CompletableFuture.failedFuture(alreadyPurging));
    return alreadyPurging;
  }

  @SuppressWarnings("unchecked")
  public ReceiveMessageRequest capturedReceiveRequest() {
    ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> captor =
        ArgumentCaptor.forClass(Consumer.class);
    verify(sqsAsyncClient).receiveMessage(captor.capture());
    return filledByCaptured(captor, ReceiveMessageRequest.builder()).build();
  }

  @SuppressWarnings("unchecked")
  public ChangeMessageVisibilityBatchRequest capturedVisibilityBatchRequest() {
    ArgumentCaptor<Consumer<ChangeMessageVisibilityBatchRequest.Builder>> captor =
        ArgumentCaptor.forClass(Consumer.class);
    verify(sqsAsyncClient).changeMessageVisibilityBatch(captor.capture());
    return filledByCaptured(captor, ChangeMessageVisibilityBatchRequest.builder()).build();
  }

  @SuppressWarnings("unchecked")
  public StartMessageMoveTaskRequest capturedMoveTaskRequest() {
    ArgumentCaptor<Consumer<StartMessageMoveTaskRequest.Builder>> captor =
        ArgumentCaptor.forClass(Consumer.class);
    verify(sqsAsyncClient).startMessageMoveTask(captor.capture());
    return filledByCaptured(captor, StartMessageMoveTaskRequest.builder()).build();
  }

  @SuppressWarnings("unchecked")
  public PurgeQueueRequest capturedPurgeRequest() {
    ArgumentCaptor<Consumer<PurgeQueueRequest.Builder>> captor =
        ArgumentCaptor.forClass(Consumer.class);
    verify(sqsAsyncClient).purgeQueue(captor.capture());
    return filledByCaptured(captor, PurgeQueueRequest.builder()).build();
  }

  private static <B> B filledByCaptured(ArgumentCaptor<Consumer<B>> captor, B builder) {
    captor.getValue().accept(builder);
    return builder;
  }
}
