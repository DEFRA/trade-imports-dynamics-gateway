package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityBatchResponse;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.PurgeQueueInProgressException;
import software.amazon.awssdk.services.sqs.model.PurgeQueueResponse;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;
import software.amazon.awssdk.services.sqs.model.StartMessageMoveTaskResponse;
import uk.gov.defra.cdp.dynamicsgateway.configuration.NotificationSqsConfig;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.GlobalExceptionHandler;
import uk.gov.defra.cdp.dynamicsgateway.filter.AdminSecretFilter;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs;

// The shared-secret filter is exercised by AdminSecretFilterTest; exclude it here so the slice tests
// the controller's own behaviour (@WebMvcTest otherwise registers Filter beans into the chain).
@WebMvcTest(value = DlqController.class,
    excludeFilters = @Filter(type = FilterType.ASSIGNABLE_TYPE, classes = AdminSecretFilter.class))
@Import({
    GlobalExceptionHandler.class,
    DlqService.class,
    DlqControllerTest.SqsConfiguration.class
})
class DlqControllerTest {

    private static final String BASE_PATH = "/dlq/notifications";
    private static final String REPLAY_ALL_PATH = BASE_PATH + "/replay-all";
    private static final String DELETE_ALL_PATH = BASE_PATH + "/delete-all";

    @TestConfiguration
    static class SqsConfiguration {
        @Bean
        NotificationSqsConfig notificationSqsConfig() {
            return new NotificationSqsConfig(
                "http://localhost:4566/000000000000/notifications.fifo",
                "http://localhost:4566/000000000000/notifications-deadletter.fifo",
                "arn:aws:sqs:eu-west-2:332499610595:notifications-deadletter.fifo",
                20,
                10);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SqsAsyncClient sqsAsyncClient;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void emptyQueue() {
        when(sqsAsyncClient.getQueueAttributes(any(Consumer.class)))
            .thenReturn(CompletableFuture.completedFuture(GetQueueAttributesResponse.builder()
                .attributes(Map.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "0"))
                .build()));
        when(sqsAsyncClient.receiveMessage(any(Consumer.class)))
            .thenReturn(CompletableFuture.completedFuture(ReceiveMessageResponse.builder().build()));
        when(sqsAsyncClient.startMessageMoveTask(any(Consumer.class)))
            .thenReturn(CompletableFuture.completedFuture(StartMessageMoveTaskResponse.builder().build()));
        when(sqsAsyncClient.purgeQueue(any(Consumer.class)))
            .thenReturn(CompletableFuture.completedFuture(PurgeQueueResponse.builder().build()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void list_returnsMessagesAndCount_inSnakeCase() throws Exception {
        Message message = Message.builder()
            .body("{\"key\":\"a\"}")
            .receiptHandle("rh-1")
            .attributes(Map.of(
                MessageSystemAttributeName.MESSAGE_GROUP_ID, "group-1",
                MessageSystemAttributeName.MESSAGE_DEDUPLICATION_ID, "id-1",
                MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, "3"))
            .build();
        when(sqsAsyncClient.getQueueAttributes(any(Consumer.class)))
            .thenReturn(CompletableFuture.completedFuture(GetQueueAttributesResponse.builder()
                .attributes(Map.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "5"))
                .build()));
        when(sqsAsyncClient.receiveMessage(any(Consumer.class)))
            .thenReturn(
                CompletableFuture.completedFuture(ReceiveMessageResponse.builder().messages(message).build()),
                CompletableFuture.completedFuture(ReceiveMessageResponse.builder().build()));
        when(sqsAsyncClient.changeMessageVisibilityBatch(any(Consumer.class)))
            .thenReturn(CompletableFuture.completedFuture(ChangeMessageVisibilityBatchResponse.builder().build()));

        mockMvc.perform(get(BASE_PATH))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.approximate_count").value(5))
            .andExpect(jsonPath("$.messages[0].id").value("id-1"))
            .andExpect(jsonPath("$.messages[0].message_group_id").value("group-1"))
            .andExpect(jsonPath("$.messages[0].approximate_receive_count").value(3));
    }

    @Test
    @SuppressWarnings("unchecked")
    void list_asksSqsForNoMoreThanTheLimitQueryParam() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "3"))
            .andExpect(status().isOk());

        ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> request = ArgumentCaptor.forClass(Consumer.class);
        verify(sqsAsyncClient).receiveMessage(request.capture());
        ReceiveMessageRequest.Builder builder = ReceiveMessageRequest.builder();
        request.getValue().accept(builder);
        assertThat(builder.build().maxNumberOfMessages()).isEqualTo(3);
    }

    @Test
    void list_returnsBadRequest_whenLimitExceedsMax() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "100000"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(sqsAsyncClient);
    }

    @Test
    void list_returnsBadRequest_whenLimitBelowMin() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "0"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(sqsAsyncClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void replayAll_startsTheMoveTask() throws Exception {
        mockMvc.perform(post(REPLAY_ALL_PATH))
            .andExpect(status().isAccepted());

        verify(sqsAsyncClient).startMessageMoveTask(any(Consumer.class));
    }

    @Test
    void replayAll_logsTheUserIdHeaderInUserId() throws Exception {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(REPLAY_ALL_PATH).header("User-Id", "operator-1"))
                .andExpect(status().isAccepted()));

        ILoggingEvent line = CapturedLogs.assertOneLine(lines, Level.INFO, "DLQ replay-all requested");
        assertThat(CapturedLogs.keyValues(line)).isEqualTo(Map.of("user.id", "operator-1"));
    }

    @Test
    void replayAll_logsUnknownInUserId_whenNoUserIdHeaderIsSent() throws Exception {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(REPLAY_ALL_PATH))
                .andExpect(status().isAccepted()));

        ILoggingEvent line = CapturedLogs.assertOneLine(lines, Level.INFO, "DLQ replay-all requested");
        assertThat(CapturedLogs.keyValues(line)).isEqualTo(Map.of("user.id", "unknown"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void replayAll_returnsBadGateway_whenAnotherMoveTaskIsAlreadyRunning() throws Exception {
        when(sqsAsyncClient.startMessageMoveTask(any(Consumer.class)))
            .thenReturn(CompletableFuture.failedFuture(SqsException.builder()
                .message("A message move task is already in progress")
                .awsErrorDetails(AwsErrorDetails.builder()
                    .errorCode("AWS.SimpleQueueService.MessageMoveTask.LimitExceeded")
                    .build())
                .build()));

        mockMvc.perform(post(REPLAY_ALL_PATH))
            .andExpect(status().isBadGateway());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteAll_purgesTheQueue() throws Exception {
        mockMvc.perform(post(DELETE_ALL_PATH))
            .andExpect(status().isAccepted());

        verify(sqsAsyncClient).purgeQueue(any(Consumer.class));
    }

    @Test
    void deleteAll_logsTheUserIdHeaderInUserId() throws Exception {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(DELETE_ALL_PATH).header("User-Id", "operator-1"))
                .andExpect(status().isAccepted()));

        ILoggingEvent line = CapturedLogs.assertOneLine(lines, Level.INFO, "DLQ delete-all requested");
        assertThat(CapturedLogs.keyValues(line)).isEqualTo(Map.of("user.id", "operator-1"));
    }

    @Test
    void deleteAll_logsUnknownInUserId_whenNoUserIdHeaderIsSent() throws Exception {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(DELETE_ALL_PATH))
                .andExpect(status().isAccepted()));

        ILoggingEvent line = CapturedLogs.assertOneLine(lines, Level.INFO, "DLQ delete-all requested");
        assertThat(CapturedLogs.keyValues(line)).isEqualTo(Map.of("user.id", "unknown"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteAll_returnsBadGateway_whenPurgeAlreadyInProgress() throws Exception {
        when(sqsAsyncClient.purgeQueue(any(Consumer.class)))
            .thenReturn(CompletableFuture.failedFuture(PurgeQueueInProgressException.builder()
                .message("Purge already in progress")
                .build()));

        mockMvc.perform(post(DELETE_ALL_PATH))
            .andExpect(status().isBadGateway());
    }
}
