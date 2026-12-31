package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertLogsStandInAsCauseFor;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.asWrittenByEcsEncoder;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.eventsWithMessage;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.keyValues;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.ServiceBusFailures.nonTransientSendFailure;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.SqsMessages.groupedMessage;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsNonRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.exceptions.SqsRetryableException;
import uk.gov.defra.cdp.dynamicsgateway.notification.outbox.OutboxEvent;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.QueueMessageSenders;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.ServiceBusFailures;

@ExtendWith(MockitoExtension.class)
class NotificationSqsListenerTest {

    @Mock
    private ServiceBusSenderClient senderClient;

    private final List<ServiceBusMessage> sentToServiceBus = new ArrayList<>();

    private NotificationSqsListener listener;
    private MeterRegistry meterRegistry;
    private JsonMapper jsonMapper;
    private PimsPayloadMapper pimsPayloadMapper;

    private static final List<String> SCHEMA_VERSIONS = List.of("0.1.0", "0.2.0", "0.3.0", "0.4.0");
    private static final String AGGREGATE_ID = "Imports.Notification.GBN-AG.GBN-AG-26-001";
    private static final String REFERENCE = "GBN-AG-26-001";
    private static final String DEDUP_ID = "11111111-2222-3333-4444-555555555555";
    private static final String EVENT_ID = "evt-99999999-8888-7777-6666-555555555555";
    private static final String RECEIVE_COUNT = "1";
    private static final UUID SQS_MESSAGE_ID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final String CORRELATION_ID = "0d0207708197a1a184aa0026b74be19a";
    private static final String VALID_BODY =
        "{\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"eventType\":\"uk.gov.defra.imports.notification.NotificationSubmitted\"}";
    private static final String ENVELOPED_BODY =
        "{\"eventId\":\"" + EVENT_ID + "\",\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"eventType\":\"uk.gov.defra.imports.notification.NotificationSubmitted\"}";

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        jsonMapper = PimsPayloadMappers.jsonMapperRefusingUnknownFields();
        pimsPayloadMapper = PimsPayloadMappers.real(jsonMapper);
        listener = listenerOver(pimsPayloadMapper);
        recordWhatServiceBusReceives();
    }

    private NotificationSqsListener listenerOver(PimsPayloadMapper mapper) {
        return new NotificationSqsListener(
            QueueMessageSenders.over(senderClient), jsonMapper, mapper, meterRegistry);
    }

    private void recordWhatServiceBusReceives() {
        lenient().doAnswer(this::recordSent).when(senderClient).sendMessage(any(ServiceBusMessage.class));
    }

    private void givenSendFailsAfterRecording(Supplier<RuntimeException> failure) {
        doAnswer(invocation -> {
            recordSent(invocation);
            throw failure.get();
        }).when(senderClient).sendMessage(any(ServiceBusMessage.class));
    }

    private Void recordSent(InvocationOnMock sendMessage) {
        sentToServiceBus.add(sendMessage.getArgument(0));
        return null;
    }

    @Test
    void receive_shouldForwardToAsb_whenValid() {
        listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        assertEveryVersionPublished(VALID_BODY, DEDUP_ID);
        assertForwardedAndFailed(SCHEMA_VERSIONS, List.of());
    }

    @Test
    void receive_shouldLogUnderTheCorrelationIdAsTraceId_soTheEventJoinsTheRequestThatPublishedIt() {
        List<ILoggingEvent> lines = loggedBy(NotificationSqsListener.class,
            () -> listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        assertThat(lines)
            .isNotEmpty()
            .allSatisfy(line -> assertThat(line.getMDCPropertyMap()).containsEntry("trace.id", CORRELATION_ID));
    }

    @Test
    void receive_shouldLogUnderTheSqsMessageIdAsTraceId_whenTheEventCarriesNoCorrelationId() {
        List<ILoggingEvent> lines = loggedBy(NotificationSqsListener.class,
            () -> listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, null, SQS_MESSAGE_ID));

        assertThat(lines)
            .isNotEmpty()
            .allSatisfy(line ->
                assertThat(line.getMDCPropertyMap()).containsEntry("trace.id", SQS_MESSAGE_ID.toString()));
    }

    @Test
    void receive_shouldLogTheBareReferenceInEventReferenceAndTheOtherValuesInTenantMessage() {
        List<ILoggingEvent> lines = loggedBy(NotificationSqsListener.class,
            () -> listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        assertOneLineWithFields(
            lines,
            Level.INFO,
            "Received notification event from SQS",
            Map.of(
                "event.reference", REFERENCE,
                "tenant.message", "sqsMessageId " + SQS_MESSAGE_ID + ", deduplicationId " + DEDUP_ID
                    + ", receiveCount 1, bodyLength " + VALID_BODY.length()));
    }

    @Test
    void receive_shouldForwardWithGeneratedUuid_whenDedupHeaderAbsentAndNoEventId() {
        listener.receive(VALID_BODY, AGGREGATE_ID, null, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        List<String> messageIds = sentMessageIds();
        assertThatCode(() -> UUID.fromString(messageIds.get(0))).doesNotThrowAnyException();
        assertThat(messageIds).isEqualTo(messageIdsFor(messageIds.get(0)));
        assertForwardedAndFailed(SCHEMA_VERSIONS, List.of());
    }

    @Test
    void receive_shouldUseBodyEventIdAsAsbMessageId_whenPresent_evenIfDedupHeaderDiffers() {
        listener.receive(ENVELOPED_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        assertEveryVersionPublished(ENVELOPED_BODY, EVENT_ID);
        assertForwardedAndFailed(SCHEMA_VERSIONS, List.of());
    }

    @Test
    void receive_shouldTreatBlankDedupHeaderAsAbsent_andMintAGeneratedId() {
        listener.receive(VALID_BODY, AGGREGATE_ID, "   ", RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        List<String> messageIds = sentMessageIds();
        assertThatCode(() -> UUID.fromString(messageIds.get(0))).doesNotThrowAnyException();
        assertThat(messageIds).isEqualTo(messageIdsFor(messageIds.get(0)));
        assertForwardedAndFailed(SCHEMA_VERSIONS, List.of());
    }

    @Test
    void receive_shouldForward_whenReceiveCountHeaderAbsent() {
        listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, null, CORRELATION_ID, SQS_MESSAGE_ID);

        assertEveryVersionPublished(VALID_BODY, DEDUP_ID);
        assertForwardedAndFailed(SCHEMA_VERSIONS, List.of());
    }

    @Test
    void receive_shouldPublishReSerialisedPimsPayload_notRawBody() {
        listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        String firstBody = sentToServiceBus.getFirst().getBody().toString();
        assertThat(firstBody).isNotEqualTo(VALID_BODY).isEqualTo(pimsV1(VALID_BODY));
    }

    @Test
    void receive_shouldThrowNonRetryable_whenAggregateIdIsNull() {
        assertThatThrownBy(() -> listener.receive(VALID_BODY, null, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class)
            .hasMessage("Missing or blank MESSAGE_GROUP_ID");

        assertThat(sentToServiceBus).isEmpty();
    }

    @Test
    void receive_shouldThrowNonRetryable_whenAggregateIdIsBlank() {
        assertThatThrownBy(() -> listener.receive(VALID_BODY, "  ", DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class)
            .hasMessageContaining("MESSAGE_GROUP_ID");

        assertThat(sentToServiceBus).isEmpty();
    }

    @Test
    void receive_shouldThrowNonRetryable_whenBodyIsNull() {
        assertThatThrownBy(() -> listener.receive(null, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class)
            .hasMessage("Empty message body");

        assertThat(sentToServiceBus).isEmpty();
    }

    @Test
    void receive_shouldThrowNonRetryable_whenBodyIsBlank() {
        assertThatThrownBy(() -> listener.receive("  ", AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class)
            .hasMessage("Empty message body");

        assertThat(sentToServiceBus).isEmpty();
    }

    @Test
    void receive_shouldThrowNonRetryable_whenBodyIsInvalidJson() {
        assertThatThrownBy(
            () -> listener.receive("not-json", AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class)
            .hasMessageContaining("not valid JSON");

        assertThat(sentToServiceBus).isEmpty();
    }

    @Test
    void receive_shouldGiveTheDiscardLineNoPartOfTheBody_whenTheBodyIsNotJsonAndHoldsAName() {
        String bodyHoldingAName = "Alice Example, 1 High Street";
        SqsNonRetryableException thrown = catchThrowableOfType(SqsNonRetryableException.class,
            () -> listener.receive(bodyHoldingAName, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        JsonNode discardLine = discardLineFor(thrown);

        assertThat(discardLine.path("error.type").asString()).isEqualTo(SqsNonRetryableException.class.getName());
        assertThat(discardLine.path("error.message").asString()).isEqualTo("Message body is not valid JSON");
        assertLogsStandInAsCauseFor(discardLine, StreamReadException.class);
        assertThat(discardLine.toString()).doesNotContain("Alice").doesNotContain("High Street");
    }

    @Test
    void receive_shouldGiveTheDiscardLineNoPartOfTheBody_whenTheBodyCannotBeMappedToTheOutboxEvent() {
        String bodyWithANameInAField = "{\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"eventType\":\"uk.gov.defra.imports.notification.NotificationSubmitted\""
            + ",\"aggregateVersion\":\"Alice Example\"}";
        SqsNonRetryableException thrown = catchThrowableOfType(SqsNonRetryableException.class,
            () -> listener.receive(bodyWithANameInAField, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        JsonNode discardLine = discardLineFor(thrown);

        assertThat(discardLine.path("error.message").asString()).isEqualTo("Failed to map body to OutboxEvent");
        assertThat(discardLine.toString()).doesNotContain("Alice");
    }

    @Test
    void receive_shouldThrowNonRetryable_whenBodyContainsUnknownField() {
        String bodyWithNewField =
            "{\"aggregateId\":\"" + AGGREGATE_ID
                + "\",\"eventType\":\"uk.gov.defra.imports.notification.NotificationSubmitted\""
                + ",\"brandNewBackendField\":\"unexpected\"}";

        assertThatThrownBy(
            () -> listener.receive(bodyWithNewField, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class);

        assertThat(sentToServiceBus).isEmpty();
        assertForwardedAndFailed(List.of(), List.of());
    }

    @Test
    void receive_shouldThrowRetryable_andCountV1AsFailed_whenAsbFailsTransiently() {
        givenSendFailsAfterRecording(ServiceBusFailures::transientSendFailure);

        assertThatThrownBy(
            () -> listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsRetryableException.class);

        verify(senderClient, times(1)).sendMessage(any(ServiceBusMessage.class));
        assertPublished(payloadFor(VALID_BODY, "0.1.0"), messageIdFor(DEDUP_ID, "0.1.0"));
        assertForwardedAndFailed(List.of(), List.of("0.1.0"));
    }

    @Test
    void receive_shouldNotRetryAndThrowNonRetryable_whenAsbFailsPermanently() {
        givenSendFailsAfterRecording(ServiceBusFailures::nonTransientSendFailure);

        assertThatThrownBy(
            () -> listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .isInstanceOf(SqsNonRetryableException.class);

        verify(senderClient, times(1)).sendMessage(any(ServiceBusMessage.class));
        assertPublished(payloadFor(VALID_BODY, "0.1.0"), messageIdFor(DEDUP_ID, "0.1.0"));
        assertForwardedAndFailed(List.of(), List.of("0.1.0"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.2.0", "0.3.0", "0.4.0"})
    void receive_shouldNotThrow_andCountOnlyThatVersionAsFailed_whenItsMappingFails(String failingVersion) {
        NotificationSqsListener listenerWithFailingMapper = listenerWhoseMapperFailsFor(failingVersion);

        assertThatCode(
            () -> listenerWithFailingMapper.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .doesNotThrowAnyException();

        assertOnlyFailed(failingVersion);
    }

    @Test
    void receive_shouldLogTheFailedVersionLine_withTheBareReferenceAndTheCause_whenAVersionFailsToMap() {
        NotificationSqsListener listenerWithFailingMapper = listenerWhoseMapperFailsFor("0.3.0");

        List<ILoggingEvent> lines = loggedBy(NotificationSqsListener.class,
            () -> listenerWithFailingMapper.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        String failureMessage = "Failed to map or publish PIMS payload; required version already forwarded, "
            + "message not retried for this failure";
        ILoggingEvent failure =
            assertOneLine(eventsWithMessage(lines, failureMessage), Level.ERROR, failureMessage);
        assertThat(keyValues(failure)).isEqualTo(Map.of(
            "event.reference", REFERENCE,
            "tenant.message",
            "schemaVersion 0.3.0, asbMessageId " + DEDUP_ID + ", forwardedSchemaVersion 0.1.0"));
        assertThat(failure.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
    }

    private NotificationSqsListener listenerWhoseMapperFailsFor(String version) {
        PimsPayloadMapper failingMapper = spy(pimsPayloadMapper);
        IllegalStateException failure = new IllegalStateException("Cannot map to PIMS v" + version);
        switch (version) {
            case "0.2.0" -> doThrow(failure).when(failingMapper).mapToV2(any());
            case "0.3.0" -> doThrow(failure).when(failingMapper).mapToV3(any());
            case "0.4.0" -> doThrow(failure).when(failingMapper).mapToV4(any());
            default -> throw new IllegalArgumentException("No mapper for version " + version);
        }
        return listenerOver(failingMapper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.2.0", "0.3.0", "0.4.0"})
    void receive_shouldForwardEveryOtherVersionAndCountOnlyThatVersionAsFailed_whenItsPublishFails(
        String failingVersion) {
        String failingMessageId = messageIdFor(DEDUP_ID, failingVersion);
        doAnswer(invocation -> {
            ServiceBusMessage message = invocation.getArgument(0);
            if (failingMessageId.equals(message.getMessageId())) {
                throw nonTransientSendFailure();
            }
            return recordSent(invocation);
        }).when(senderClient).sendMessage(any(ServiceBusMessage.class));

        assertThatCode(() -> listener.receive(VALID_BODY, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID))
            .doesNotThrowAnyException();

        for (String version : SCHEMA_VERSIONS) {
            if (!version.equals(failingVersion)) {
                assertPublished(payloadFor(VALID_BODY, version), messageIdFor(DEDUP_ID, version));
            }
        }
        assertOnlyFailed(failingVersion);
    }

    @Test
    void receive_shouldForwardNotificationSubmissionAmended() {
        String body = "{\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"eventType\":\"uk.gov.defra.imports.notification.NotificationSubmissionAmended\"}";

        listener.receive(body, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        assertEveryVersionPublished(body, DEDUP_ID);
        assertForwardedAndFailed(SCHEMA_VERSIONS, List.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "uk.gov.defra.trade.imports.animals.NotificationEdited",
        "uk.gov.defra.unknown.SomeInternalEvent",
        ""
    })
    void receive_shouldDropEvent_whenEventTypeIsNotWhitelisted(String eventType) {
        String body = "{\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"eventType\":\"" + eventType + "\"}";

        listener.receive(body, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID);

        assertThat(sentToServiceBus).isEmpty();
        assertForwardedAndFailed(List.of(), List.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"name\":\"NotificationSubmitted\"}", "[\"NotificationSubmitted\"]"})
    void receive_shouldDropEventWithOneDropLine_whenEventTypeIsNotText(String eventType) {
        String body = "{\"aggregateId\":\"" + AGGREGATE_ID + "\",\"eventType\":" + eventType + "}";

        List<ILoggingEvent> lines = loggedBy(NotificationSqsListener.class,
            () -> listener.receive(body, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        String dropMessage = "Dropping non-external event type";
        assertOneLine(eventsWithMessage(lines, dropMessage), Level.INFO, dropMessage);
        assertThat(sentToServiceBus).isEmpty();
        assertForwardedAndFailed(List.of(), List.of());
    }

    @Test
    void receive_shouldLogTheDropLineWithTheBareReferenceAndTheEventTypeInTenantMessage() {
        String body = "{\"aggregateId\":\"" + AGGREGATE_ID
            + "\",\"eventType\":\"uk.gov.defra.unknown.SomeInternalEvent\"}";

        List<ILoggingEvent> lines = loggedBy(NotificationSqsListener.class,
            () -> listener.receive(body, AGGREGATE_ID, DEDUP_ID, RECEIVE_COUNT, CORRELATION_ID, SQS_MESSAGE_ID));

        String dropMessage = "Dropping non-external event type";
        ILoggingEvent drop = assertOneLine(eventsWithMessage(lines, dropMessage), Level.INFO, dropMessage);
        assertThat(keyValues(drop)).isEqualTo(Map.of(
            "event.reference", REFERENCE,
            "tenant.message", "eventType uk.gov.defra.unknown.SomeInternalEvent"));
    }

    private JsonNode discardLineFor(SqsNonRetryableException thrown) {
        NotificationErrorHandler errorHandler = new NotificationErrorHandler(meterRegistry);
        Message<Object> message = groupedMessage();

        List<ILoggingEvent> lines = loggedBy(NotificationErrorHandler.class,
            () -> errorHandler.handle(message, thrown));

        ILoggingEvent line = assertOneLine(lines, Level.ERROR, "Non-retryable error, message will be deleted");
        return asWrittenByEcsEncoder(line);
    }

    private void assertEveryVersionPublished(String body, String baseMessageId) {
        for (String version : SCHEMA_VERSIONS) {
            assertPublished(payloadFor(body, version), messageIdFor(baseMessageId, version));
        }
    }

    private void assertPublished(String payload, String messageId) {
        assertThat(sentToServiceBus)
            .anySatisfy(message -> {
                assertThat(message.getBody()).hasToString(payload);
                assertThat(message.getSessionId()).isEqualTo(AGGREGATE_ID);
                assertThat(message.getMessageId()).isEqualTo(messageId);
            });
    }

    private List<String> sentMessageIds() {
        return sentToServiceBus.stream().map(ServiceBusMessage::getMessageId).toList();
    }

    private String payloadFor(String body, String version) {
        return switch (version) {
            case "0.1.0" -> pimsV1(body);
            case "0.2.0" -> pims(body, pimsPayloadMapper::mapToV2);
            case "0.3.0" -> pims(body, pimsPayloadMapper::mapToV3);
            case "0.4.0" -> pims(body, pimsPayloadMapper::mapToV4);
            default -> throw new IllegalArgumentException("No payload for version " + version);
        };
    }

    private static String messageIdFor(String baseMessageId, String version) {
        int index = SCHEMA_VERSIONS.indexOf(version);
        return index == 0 ? baseMessageId : baseMessageId + "-v" + (index + 1);
    }

    private static List<String> messageIdsFor(String baseMessageId) {
        return SCHEMA_VERSIONS.stream().map(version -> messageIdFor(baseMessageId, version)).toList();
    }

    private void assertOnlyFailed(String failingVersion) {
        assertForwardedAndFailed(
            SCHEMA_VERSIONS.stream().filter(version -> !version.equals(failingVersion)).toList(),
            List.of(failingVersion));
    }

    private void assertForwardedAndFailed(List<String> forwardedVersions, List<String> failedVersions) {
        for (String version : SCHEMA_VERSIONS) {
            assertThat(counterValue("forwarded", version))
                .as("forwarded " + version)
                .isEqualTo(forwardedVersions.contains(version) ? 1.0 : 0.0);
            assertThat(failedCount(version))
                .as("failed " + version)
                .isEqualTo(failedVersions.contains(version) ? 1.0 : 0.0);
        }
    }

    private String pimsV1(String rawBody) {
        try {
            return pimsPayloadMapper.mapToV1(pimsPayloadMapper.parse(jsonMapper.readTree(rawBody)));
        } catch (Exception e) {
            throw new RuntimeException("Failed to compute expected v0.1.0 PIMS payload for: " + rawBody,
                e);
        }
    }

    private String pims(String rawBody, Function<OutboxEvent, String> mapToPayload) {
        try {
            return mapToPayload.apply(pimsPayloadMapper.parse(jsonMapper.readTree(rawBody)));
        } catch (Exception e) {
            throw new RuntimeException("Failed to compute expected PIMS payload for: " + rawBody, e);
        }
    }

    private double counterValue(String outcome, String schemaVersion) {
        return meterRegistry.counter("notification.message", "outcome", outcome,
            "schema.version", schemaVersion).count();
    }

    private double failedCount(String schemaVersion) {
        return counterValue("failed", schemaVersion);
    }
}
