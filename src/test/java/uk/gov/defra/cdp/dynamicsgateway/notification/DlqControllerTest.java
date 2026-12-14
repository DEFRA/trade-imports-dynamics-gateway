package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.DLQ_URL;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.EMPTY;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.DlqSqsStubs.GROUP_ID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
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
    void list_returnsMessagesAndCount_inSnakeCase() throws Exception {
        Message message = sqs.message("id-1", "{\"key\":\"a\"}", 3, "rh-1");
        sqs.stubGetCount("5");
        sqs.stubReceive(sqs.batch(message), EMPTY);
        sqs.stubChangeVisibilityBatch();

        mockMvc.perform(get(BASE_PATH))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.approximate_count").value(5))
            .andExpect(jsonPath("$.messages[0].id").value("id-1"))
            .andExpect(jsonPath("$.messages[0].message_group_id").value(GROUP_ID))
            .andExpect(jsonPath("$.messages[0].approximate_receive_count").value(3));
    }

    @Test
    void list_asksSqsForNoMoreThanTheLimitQueryParam() throws Exception {
        mockMvc.perform(get(BASE_PATH).param("limit", "3"))
            .andExpect(status().isOk());

        assertThat(sqs.capturedReceiveRequest().maxNumberOfMessages()).isEqualTo(3);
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

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ replay-all requested", Map.of("user.id", "operator-1"));
    }

    @Test
    void replayAll_logsNoUserId_whenNoUserIdHeaderIsSent() throws Exception {
        List<ILoggingEvent> lines = CapturedLogs.loggedBy(DlqController.class, () ->
            mockMvc.perform(post(REPLAY_ALL_PATH))
                .andExpect(status().isAccepted()));

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ replay-all requested", Map.of());
    }

    @Test
    void replayAll_returnsBadGateway_whenAnotherMoveTaskIsAlreadyRunning() throws Exception {
        sqs.stubStartMoveTaskAlreadyRunning();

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

        CapturedLogs.assertOneLineWithFields(
            lines, Level.INFO, "DLQ delete-all requested", Map.of("user.id", "operator-1"));
    }

    @Test
    void deleteAll_logsNoUserId_whenNoUserIdHeaderIsSent() throws Exception {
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
