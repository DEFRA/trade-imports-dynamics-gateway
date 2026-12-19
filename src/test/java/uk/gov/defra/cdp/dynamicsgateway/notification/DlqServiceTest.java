package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static uk.gov.defra.cdp.dynamicsgateway.notification.OutboxEventFixtures.DEFAULT_REFERENCE;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.asWrittenByEcsEncoder;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertLogsStandInFor;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.eventsWithMessage;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.keyValues;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.DLQ_ARN;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.DLQ_URL;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.EMPTY;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.GROUP_ID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.PurgeQueueInProgressException;
import software.amazon.awssdk.services.sqs.model.SqsException;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs;

@ExtendWith(MockitoExtension.class)
class DlqServiceTest {

    private static final String BODY_HOLDING_A_NAME = "Alice Example, 1 High Street";

    @Mock
    private SqsAsyncClient sqsAsyncClient;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private DlqSqsStubs sqs;

    @BeforeEach
    void setUp() {
        sqs = new DlqSqsStubs(sqsAsyncClient);
    }

    private DlqService service(String dlqUrl) {
        return new DlqService(sqsAsyncClient, DlqSqsStubs.sqsConfig(dlqUrl), objectMapper);
    }

    private void givenTwoMessagesOnDlq(String approximateCount) {
        sqs.stubReceive(sqs.batch(
            sqs.message("dedup-1", "{\"key\":\"a\"}", 3, "rh-1"),
            sqs.message("dedup-2", "{\"key\":\"b\"}", 4, "rh-2")), EMPTY);
        sqs.stubGetCount(approximateCount);
    }

    @Test
    void list_projectsMessagesToDtosWithApproximateCount() {
        // Given
        givenTwoMessagesOnDlq("7");
        sqs.stubChangeVisibilityBatch();

        // When
        DlqListResponse response = service(DLQ_URL).list(10);

        // Then
        assertThat(response.approximateCount()).isEqualTo(7L);
        assertThat(response.messages()).hasSize(2);
        DlqMessage first = response.messages().getFirst();
        assertThat(first.id()).isEqualTo("dedup-1");
        assertThat(first.messageGroupId()).isEqualTo(GROUP_ID);
        assertThat(first.deduplicationId()).isEqualTo("dedup-1");
        assertThat(first.approximateReceiveCount()).isEqualTo(3);
        assertThat(first.body()).isEqualTo("{\"key\":\"a\"}");
    }

    @Test
    void list_logsTheListedMessageCountInTenantMessage() {
        givenTwoMessagesOnDlq("7");
        sqs.stubChangeVisibilityBatch();

        List<ILoggingEvent> lines = loggedBy(DlqService.class, () -> service(DLQ_URL).list(10));

        assertOneLineWithFields(
            lines, Level.INFO, "Listed DLQ messages", Map.of("tenant.message", "count 2"));
    }

    @Test
    void list_usesEventIdFromBodyAsId_whenPresent() {
        // Given
        sqs.stubReceive(sqs.batch(sqs.message("dedup-1", "{\"eventId\":\"evt-99\"}", 3, "rh-1")), EMPTY);
        sqs.stubGetCount("1");
        sqs.stubChangeVisibilityBatch();

        // When
        DlqListResponse response = service(DLQ_URL).list(10);

        // Then
        assertThat(response.messages().getFirst().id()).isEqualTo("evt-99");
        assertThat(response.messages().getFirst().deduplicationId()).isEqualTo("dedup-1");
    }

    @Test
    void list_fallsBackToDeduplicationId_whenBodyIsNotParseableJson() {
        givenOneMessageOnDlqWithABodyHoldingAName();

        DlqListResponse response = service(DLQ_URL).list(10);

        assertThat(response.messages().getFirst().id()).isEqualTo("dedup-7");
        assertThat(response.messages().getFirst().deduplicationId()).isEqualTo("dedup-7");
        assertThat(response.messages().getFirst().body()).isEqualTo(BODY_HOLDING_A_NAME);
    }

    @Test
    void list_shouldLogTheParseFailureWithTheReferenceAndDeduplicationIdAndNoPartOfTheBody_whenBodyIsNotParseableJson() {
        givenOneMessageOnDlqWithABodyHoldingAName();

        List<ILoggingEvent> lines = loggedBy(DlqService.class, () -> service(DLQ_URL).list(10));

        String parseFailure = "Could not parse body to read eventId";
        ILoggingEvent line =
            assertOneLine(eventsWithMessage(lines, parseFailure), Level.WARN, parseFailure);
        assertThat(keyValues(line))
            .isEqualTo(
                Map.of(
                    "event.reference", DEFAULT_REFERENCE,
                    "tenant.message", "deduplicationId dedup-7"));
        assertLogsStandInFor(line, JsonParseException.class);
        assertThat(asWrittenByEcsEncoder(line).toString())
            .doesNotContain("Alice")
            .doesNotContain("Example")
            .doesNotContain("High Street");
    }

    private void givenOneMessageOnDlqWithABodyHoldingAName() {
        sqs.stubReceive(sqs.batch(sqs.message("dedup-7", BODY_HOLDING_A_NAME, 3, "rh-1")), EMPTY);
        sqs.stubGetCount("1");
        sqs.stubChangeVisibilityBatch();
    }

    @Test
    void list_pagesAcrossReceivesUpToLimit_andReleasesBrowsedInOneBatch() {
        // Given
        sqs.stubReceive(
            sqs.batch(sqs.message("dedup-1", "{\"key\":\"a\"}", 3, "rh-1"),
                  sqs.message("dedup-2", "{\"key\":\"b\"}", 3, "rh-2")),
            sqs.batch(sqs.message("dedup-3", "{\"key\":\"c\"}", 3, "rh-3")),
            EMPTY);
        sqs.stubGetCount("3");
        sqs.stubChangeVisibilityBatch();

        // When
        DlqListResponse response = service(DLQ_URL).list(50);

        // Then
        assertThat(response.messages())
            .extracting(DlqMessage::id)
            .containsExactly("dedup-1", "dedup-2", "dedup-3");
        // Non-destructive: all three browsed messages released in a single batch, none deleted.
        assertThat(sqs.capturedVisibilityBatchRequest().entries()).hasSize(3);
        verify(sqsAsyncClient, never()).deleteMessageBatch(any(Consumer.class));
    }

    @Test
    void list_stopsAtLimit_andDoesNotDrainQueue_whenMoreMessagesRemain() {
        // Given
        // 15 messages sit on the DLQ but the caller asks for only 10. SQS caps a receive at 10, so a
        // full first batch already reaches the limit and the paging loop must stop once
        // collected.size() >= limit rather than draining the queue — the remaining five are never
        // received. The second stubbed batch models those five and must go untouched.
        Message[] firstTen = IntStream.rangeClosed(1, 10)
            .mapToObj(i -> sqs.message("dedup-" + i, "{\"key\":\"" + i + "\"}", 3, "rh-" + i))
            .toArray(Message[]::new);
        Message[] remainingFive = IntStream.rangeClosed(11, 15)
            .mapToObj(i -> sqs.message("dedup-" + i, "{\"key\":\"" + i + "\"}", 3, "rh-" + i))
            .toArray(Message[]::new);
        sqs.stubReceive(sqs.batch(firstTen), sqs.batch(remainingFive));
        sqs.stubGetCount("15");
        sqs.stubChangeVisibilityBatch();

        // When
        DlqListResponse response = service(DLQ_URL).list(10);

        // Then
        assertThat(response.messages()).hasSize(10);
        assertThat(response.messages())
            .extracting(DlqMessage::deduplicationId)
            .containsExactly(
                "dedup-1", "dedup-2", "dedup-3", "dedup-4", "dedup-5",
                "dedup-6", "dedup-7", "dedup-8", "dedup-9", "dedup-10");
        assertThat(response.approximateCount()).isEqualTo(15L);
        // Exactly one receive: the loop stopped at the limit instead of fetching the remaining five.
        verify(sqsAsyncClient, times(1)).receiveMessage(any(Consumer.class));
        assertThat(sqs.capturedVisibilityBatchRequest().entries()).hasSize(10);
    }

    @Test
    void list_stillReturnsBrowsedMessages_whenReleaseFails() {
        // Given
        givenTwoMessagesOnDlq("2");
        // Release is best-effort: a failed changeMessageVisibilityBatch must be swallowed so a
        // non-destructive browse still succeeds and returns what it saw, rather than propagating out.
        when(sqsAsyncClient.changeMessageVisibilityBatch(any(Consumer.class)))
            .thenReturn(CompletableFuture.failedFuture(
                SqsException.builder().message("release boom").build()));

        // When
        DlqListResponse response = service(DLQ_URL).list(10);

        // Then
        assertThat(response.approximateCount()).isEqualTo(2L);
        assertThat(response.messages())
            .extracting(DlqMessage::id)
            .containsExactly("dedup-1", "dedup-2");
    }

    @Test
    void replayAll_startsMoveTask_sourcedFromConfiguredDlqArn() {
        // Given
        sqs.stubStartMoveTask();

        // When
        service(DLQ_URL).replayAll();

        // Then
        assertThat(sqs.capturedMoveTaskRequest().sourceArn()).isEqualTo(DLQ_ARN);
    }

    @Test
    void replayAll_throwsCompletionException_whenAnotherMoveTaskIsAlreadyRunning() {
        // Given
        SqsException limitExceeded = sqs.stubStartMoveTaskAlreadyRunning();

        // When / Then
        // join() wraps the SDK exception in a CompletionException; GlobalExceptionHandler unwraps it.
        DlqService service = service(DLQ_URL);
        assertThatThrownBy(service::replayAll)
            .isInstanceOf(CompletionException.class)
            .cause().isSameAs(limitExceeded);
    }

    @Test
    void deleteAll_purgesQueue() {
        // Given
        sqs.stubPurgeQueue();

        // When
        service(DLQ_URL).deleteAll();

        // Then
        assertThat(sqs.capturedPurgeRequest().queueUrl()).isEqualTo(DLQ_URL);
    }

    @Test
    void deleteAll_throwsCompletionException_whenPurgeAlreadyInProgress() {
        // Given
        PurgeQueueInProgressException alreadyPurging = sqs.stubPurgeQueueAlreadyInProgress();

        // When / Then
        DlqService service = service(DLQ_URL);
        assertThatThrownBy(service::deleteAll)
            .isInstanceOf(CompletionException.class)
            .cause().isSameAs(alreadyPurging);
    }
}
