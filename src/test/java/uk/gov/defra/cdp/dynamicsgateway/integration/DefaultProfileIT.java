package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.FlociSqsClients.syncClient;

import io.awspring.cloud.sqs.listener.AbstractMessageListenerContainer;
import io.awspring.cloud.sqs.listener.MessageListenerContainer;
import io.awspring.cloud.sqs.listener.MessageListenerContainerRegistry;
import io.floci.testcontainers.FlociContainer;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.ContainerImages;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.TestCertificates;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "logging.config=classpath:logback-integration-test.xml")
class DefaultProfileIT {

    private static final String AWS_REGION = "eu-west-2";
    private static final String QUEUE_NAME = "trade_imports_animals_eu_notifications_gateway.fifo";
    private static final String DLQ_NAME = "trade_imports_animals_eu_notifications_gateway-deadletter.fifo";

    @SuppressWarnings("resource")
    private static final FlociContainer FLOCI = new FlociContainer(ContainerImages.named("floci"))
        .withRegion(AWS_REGION);

    private static final String QUEUE_URL;
    private static final String DLQ_URL;
    private static final String DLQ_ARN;

    static {
        FLOCI.start();
        try (SqsClient sqs = syncClient(FLOCI, AWS_REGION)) {
            QUEUE_URL = createFifoQueue(sqs, QUEUE_NAME);
            DLQ_URL = createFifoQueue(sqs, DLQ_NAME);
            DLQ_ARN = sqs.getQueueAttributes(attributes -> attributes
                    .queueUrl(DLQ_URL)
                    .attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes()
                .get(QueueAttributeName.QUEUE_ARN);
        }
    }

    @DynamicPropertySource
    static void cdpVariables(DynamicPropertyRegistry registry) {
        registry.add("NOTIFICATION_SQS_FIFO_QUEUE_URL", () -> QUEUE_URL);
        registry.add("NOTIFICATION_SQS_DLQ_URL", () -> DLQ_URL);
        registry.add("NOTIFICATION_SQS_DLQ_ARN", () -> DLQ_ARN);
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
    private MessageListenerContainerRegistry listenerContainers;

    @Test
    void startsWithNoProfileActive() {
        assertThat(environment.getActiveProfiles()).isEmpty();
    }

    @Test
    void listensOnTheQueueNamedByTheCdpQueueUrlVariable() {
        assertThat(listenerContainers.getListenerContainers())
            .singleElement()
            .satisfies(container -> {
                assertThat(container.isRunning()).isTrue();
                assertThat(queueNamesOf(container)).containsExactly(QUEUE_URL);
            });
    }

    private static Iterable<String> queueNamesOf(MessageListenerContainer<?> container) {
        return ((AbstractMessageListenerContainer<?, ?, ?>) container).getQueueNames();
    }

    private static String createFifoQueue(SqsClient sqs, String queueName) {
        return sqs.createQueue(queue -> queue
                .queueName(queueName)
                .attributes(Map.of(QueueAttributeName.FIFO_QUEUE, "true")))
            .queueUrl();
    }
}
