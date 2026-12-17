package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.amqp.AmqpRetryOptions;
import com.azure.core.amqp.exception.AmqpErrorCondition;
import com.azure.core.amqp.exception.AmqpException;
import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceiverClient;
import com.azure.messaging.servicebus.ServiceBusSessionReceiverClient;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.azure.ServiceBusEmulatorContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import org.testcontainers.utility.MountableFile;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedConsole;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("integration-test")
public abstract class IntegrationBase {

    private static final Logger log = LoggerFactory.getLogger(IntegrationBase.class);

    static final String QUEUE_NAME = "test-queue";

    private static final Network NETWORK = Network.newNetwork();

    private static final MSSQLServerContainer MSSQL_CONTAINER =
        new MSSQLServerContainer(DockerImageName.parse("mcr.microsoft.com/mssql/server:2022-CU14-ubuntu-22.04"))
            .acceptLicense()
            .withNetwork(NETWORK)
            .withNetworkAliases("sqledge")
            .waitingFor(Wait.forListeningPort());

    static final ServiceBusEmulatorContainer SERVICE_BUS_CONTAINER =
        new ServiceBusEmulatorContainer(
            DockerImageName.parse("mcr.microsoft.com/azure-messaging/servicebus-emulator:1.1.2"))
            .acceptLicense()
            .withNetwork(NETWORK)
            .withMsSqlServerContainer(MSSQL_CONTAINER)
            .withConfig(MountableFile.forClasspathResource("servicebus-config.json"));

    static {
        MSSQL_CONTAINER.start();
        SERVICE_BUS_CONTAINER.start();
    }

    @Autowired
    private TestRestTemplate eventsClient;

    @DynamicPropertySource
    static void setProperties(DynamicPropertyRegistry registry) {
        registry.add("azure.servicebus.connection-string",
            () -> SERVICE_BUS_CONTAINER.getConnectionString() + "EntityPath=" + QUEUE_NAME);
    }

    ResponseEntity<String> postEvent(String aggregateId) {
        return postEvent(aggregateId, new HttpHeaders());
    }

    ResponseEntity<String> postEvent(String aggregateId, String traceId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("x-cdp-request-id", traceId);
        return postEvent(aggregateId, headers);
    }

    CapturedConsole consoleWhilePosting(String aggregateId, String traceId) {
        CapturedConsole console = CapturedConsole.captureSystemOut();
        try (console) {
            postEvent(aggregateId, traceId);
        }
        return console;
    }

    static void assertRequestFieldsNested(JsonNode line, String traceId) {
        assertThat(line.path("trace").path("id").asText()).isEqualTo(traceId);
        assertThat(line.path("http").path("request").path("method").asText()).isEqualTo("POST");
        assertThat(line.path("url").path("path").asText()).isEqualTo("/events");
        assertThat(line.has("trace.id")).isFalse();
        assertThat(line.has("http.request.method")).isFalse();
        assertThat(line.has("url.path")).isFalse();
    }

    private ResponseEntity<String> postEvent(String aggregateId, HttpHeaders headers) {
        headers.setContentType(MediaType.APPLICATION_JSON);
        return eventsClient.postForEntity(
            "/events",
            new HttpEntity<>("{\"aggregateId\":\"" + aggregateId + "\"}", headers),
            String.class);
    }

    protected static List<ServiceBusReceivedMessage> consumeFromNextAsbSession(int maxMessages, Duration timeout) {
        try (ServiceBusSessionReceiverClient sessionReceiver = newAsbSessionReceiver(timeout);
             ServiceBusReceiverClient receiver = sessionReceiver.acceptNextSession()) {
            return receiver.receiveMessages(maxMessages, timeout).stream().toList();
        } catch (AmqpException e) {
            if (e.isTransient() || AmqpErrorCondition.TIMEOUT_ERROR.equals(e.getErrorCondition())) {
                log.debug("No ASB session available within {}", timeout, e);
                return List.of();
            }
            throw e;
        } catch (IllegalStateException e) {
            if (isSessionAcceptTimeout(e)) {
                log.debug("No ASB session available within {}", timeout, e);
                return List.of();
            }
            throw e;
        }
    }

    protected static Optional<ServiceBusReceivedMessage> receiveFirstFromAsbSession(
            String sessionId, Duration receiveTimeout) {
        try (ServiceBusSessionReceiverClient sessionReceiver = newAsbSessionReceiver(receiveTimeout);
             ServiceBusReceiverClient receiver = sessionReceiver.acceptSession(sessionId)) {
            return receiver.receiveMessages(1, receiveTimeout).stream().findFirst();
        }
    }

    protected static void drainAsb() {
        int emptyPolls = 0;
        for (int attempt = 0; attempt < 30; attempt++) {
            if (consumeFromNextAsbSession(10, Duration.ofSeconds(1)).isEmpty()) {
                emptyPolls++;
                if (emptyPolls >= 3) {
                    return;
                }
            } else {
                emptyPolls = 0;
            }
        }
        log.warn("ASB queue still returning messages after drain attempts; counts may be unreliable");
    }

    private static boolean isSessionAcceptTimeout(Throwable exception) {
        String message = exception.getMessage();
        return message != null && message.contains("timeout");
    }

    private static ServiceBusSessionReceiverClient newAsbSessionReceiver(Duration tryTimeout) {
        return new ServiceBusClientBuilder()
            .connectionString(SERVICE_BUS_CONTAINER.getConnectionString())
            .retryOptions(new AmqpRetryOptions().setTryTimeout(tryTimeout).setMaxRetries(0))
            .sessionReceiver()
            .queueName(QUEUE_NAME)
            .receiveMode(ServiceBusReceiveMode.RECEIVE_AND_DELETE)
            .buildClient();
    }
}
