package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.FlociQueues.createFifoQueue;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.FlociQueues.queueArn;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.FlociSqsClients.syncClient;

import io.awspring.cloud.sqs.listener.AbstractMessageListenerContainer;
import io.awspring.cloud.sqs.listener.MessageListenerContainer;
import io.awspring.cloud.sqs.listener.MessageListenerContainerRegistry;
import io.floci.testcontainers.FlociContainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.sqs.SqsClient;
import uk.gov.defra.cdp.dynamicsgateway.configuration.NotificationSqsConfig;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.ContainerImages;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.TestCertificates;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "logging.config=classpath:logback-integration-test.xml")
class DefaultProfileIT {

    private static final String AWS_REGION = "eu-west-2";
    private static final String QUEUE_BASE_NAME = "trade_imports_animals_eu_notifications_gateway";
    private static final String FIFO_SUFFIX = ".fifo";

    @SuppressWarnings("resource")
    private static final FlociContainer FLOCI = new FlociContainer(ContainerImages.named("floci"))
        .withRegion(AWS_REGION);

    private static final String QUEUE_URL;
    private static final String QUEUE_ARN;
    private static final String DLQ_URL;
    private static final String DLQ_ARN;

    static {
        FLOCI.start();
        try (SqsClient sqs = syncClient(FLOCI, AWS_REGION)) {
            QUEUE_URL = createFifoQueue(sqs, QUEUE_BASE_NAME + FIFO_SUFFIX);
            QUEUE_ARN = queueArn(sqs, QUEUE_URL);
            DLQ_URL = createFifoQueue(sqs, QUEUE_BASE_NAME + "-deadletter" + FIFO_SUFFIX);
            DLQ_ARN = queueArn(sqs, DLQ_URL);
        }
    }

    @DynamicPropertySource
    static void cdpVariables(DynamicPropertyRegistry registry) {
        registry.add("NOTIFICATION_SQS_QUEUE_URL", () -> withoutFifoSuffix(QUEUE_URL));
        registry.add("NOTIFICATION_SQS_ARN", () -> withoutFifoSuffix(QUEUE_ARN));
        registry.add("AZURE_SERVICE_BUS_CONNECTION_STRING", () ->
            "Endpoint=sb://pims.servicebus.windows.net/;SharedAccessKeyName=send;SharedAccessKey=c2VuZA==;EntityPath=events");
        registry.add("TRUSTSTORE_CDP_ROOT_CA", TestCertificates::base64CertificatePem);
        registry.add("TRADE_IMPORTS_ANIMALS_ADMIN_SECRET", () -> "admin-secret");
        registry.add("ENVIRONMENT", () -> "dev");
        registry.add("AWS_EMF_ENVIRONMENT", () -> "Local");
        registry.add("app.aws.endpoint-override", FLOCI::getEndpoint);
        registry.add("app.aws.access-key-id", FLOCI::getAccessKey);
        registry.add("app.aws.secret-access-key", FLOCI::getSecretKey);
    }

    @Autowired
    private Environment environment;

    @Autowired
    private NotificationSqsConfig notificationSqs;

    @Autowired
    private MessageListenerContainerRegistry listenerContainers;

    @Test
    void startsWithNoProfileActive() {
        assertThat(environment.getActiveProfiles()).isEmpty();
    }

    @Test
    void resolvesTheFifoQueueAndItsDeadLetterQueueFromTheCdpQueueVariables() {
        assertThat(notificationSqs.queueUrl()).isEqualTo(QUEUE_URL);
        assertThat(notificationSqs.dlqUrl()).isEqualTo(DLQ_URL);
        assertThat(notificationSqs.dlqArn()).isEqualTo(DLQ_ARN);
    }

    @Test
    void listensOnTheFifoQueue() {
        assertThat(listenerContainers.getListenerContainers())
            .singleElement()
            .satisfies(container -> {
                assertThat(container.isRunning()).isTrue();
                assertThat(queueNamesOf(container)).containsExactly(QUEUE_URL);
            });
    }

    private static String withoutFifoSuffix(String queueUrlOrArn) {
        return queueUrlOrArn.substring(0, queueUrlOrArn.length() - FIFO_SUFFIX.length());
    }

    private static Iterable<String> queueNamesOf(MessageListenerContainer<?> container) {
        return ((AbstractMessageListenerContainer<?, ?, ?>) container).getQueueNames();
    }
}
