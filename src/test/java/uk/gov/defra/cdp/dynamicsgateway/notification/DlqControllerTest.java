package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.DLQ_ARN;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.DLQ_URL;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.EMPTY;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.GROUP_ID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.Message;
import uk.gov.defra.cdp.dynamicsgateway.configuration.NotificationSqsConfig;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.GlobalExceptionHandler;
import uk.gov.defra.cdp.dynamicsgateway.filter.AdminSecretFilter;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs;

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
            return DlqSqsStubs.sqsConfig(DLQ_URL);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SqsAsyncClient sqsAsyncClient;

    private DlqSqsStubs sqs;

    @BeforeEach
    void emptyQueue() {
        sqs = new DlqSqsStubs(sqsAsyncClient);
        sqs.stubGetCount("0");
        sqs.stubReceive(EMPTY);
        sqs.stubStartMoveTask();
        sqs.stubPurgeQueue();
    }

    @Test
    void list_returnsEveryMessageFieldAndTheCount_inSnakeCase() throws Exception {
        Message message = sqs.message("dedup-1", "{\"eventId\":\"evt-1\"}", 3, "rh-1");
        sqs.stubGetCount("5");
        sqs.stubReceive(sqs.batch(message), EMPTY);
        sqs.stubChangeVisibilityBatch();

        mockMvc.perform(get(BASE_PATH))
            .andExpect(status().isOk())
            .andExpect(content().json("""
                {
                  "messages": [
                    {
                      "id": "evt-1",
                      "message_group_id": "%s",
                      "deduplication_id": "dedup-1",
                      "approximate_receive_count": 3,
                      "body": "{\\"eventId\\":\\"evt-1\\"}"
                    }
                  ],
                  "approximate_count": 5
                }
                """.formatted(GROUP_ID), JsonCompareMode.STRICT));
    }

    @Test
    void list_asksSqsForNoMoreThanTheLimitQueryParam() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "3"))
            .andExpect(status().isOk());

        assertThat(sqs.capturedReceiveRequest().maxNumberOfMessages()).isEqualTo(3);
    }

    @Test
    void list_returnsTheBadRequestProblem_whenLimitExceedsMax() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "100000").header("x-cdp-request-id", "trace-limit"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("""
                {
                  "type": "/problems/bad-request",
                  "title": "Bad Request",
                  "status": 400,
                  "detail": "Request parameter is invalid",
                  "instance": "/dlq/notifications",
                  "traceId": "trace-limit"
                }
                """, JsonCompareMode.STRICT));

        verifyNoInteractions(sqsAsyncClient);
    }

    @Test
    void list_returnsBadRequest_whenLimitBelowMin() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "0"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(sqsAsyncClient);
    }

    @Test
    void replayAll_startsTheMoveTask() throws Exception {
        mockMvc.perform(post(REPLAY_ALL_PATH))
            .andExpect(status().isAccepted());

        assertThat(sqs.capturedMoveTaskRequest().sourceArn()).isEqualTo(DLQ_ARN);
    }

    @Test
    void replayAll_logsTheUserIdHeaderInUserId() {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(REPLAY_ALL_PATH).header("User-Id", "operator-1"))
                .andExpect(status().isAccepted()));

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ replay-all requested", Map.of("user.id", "operator-1"));
    }

    @Test
    void replayAll_logsNoUserId_whenNoUserIdHeaderIsSent() {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(REPLAY_ALL_PATH))
                .andExpect(status().isAccepted()));

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ replay-all requested", Map.of());
    }

    @Test
    void replayAll_returnsTheUpstreamErrorProblem_whenAnotherMoveTaskIsAlreadyRunning() throws Exception {
        sqs.stubStartMoveTaskAlreadyRunning();

        mockMvc.perform(post(REPLAY_ALL_PATH))
            .andExpect(status().isBadGateway())
            .andExpect(content().json("""
                {
                  "type": "/problems/upstream-error",
                  "title": "Upstream Service Error",
                  "status": 502,
                  "detail": "Failed to complete the requested SQS operation",
                  "instance": "/dlq/notifications/replay-all"
                }
                """, JsonCompareMode.STRICT));
    }

    @Test
    void deleteAll_purgesTheQueue() throws Exception {
        mockMvc.perform(post(DELETE_ALL_PATH))
            .andExpect(status().isAccepted());

        assertThat(sqs.capturedPurgeRequest().queueUrl()).isEqualTo(DLQ_URL);
    }

    @Test
    void deleteAll_logsTheUserIdHeaderInUserId() {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(DELETE_ALL_PATH).header("User-Id", "operator-1"))
                .andExpect(status().isAccepted()));

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ delete-all requested", Map.of("user.id", "operator-1"));
    }

    @Test
    void deleteAll_logsNoUserId_whenNoUserIdHeaderIsSent() {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(DELETE_ALL_PATH))
                .andExpect(status().isAccepted()));

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ delete-all requested", Map.of());
    }

    @Test
    void deleteAll_returnsBadGateway_whenPurgeAlreadyInProgress() throws Exception {
        sqs.stubPurgeQueueAlreadyInProgress();

        mockMvc.perform(post(DELETE_ALL_PATH))
            .andExpect(status().isBadGateway());
    }
}
