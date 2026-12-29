package uk.gov.defra.cdp.dynamicsgateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.amqp.AmqpTransportType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.validation.FieldError;

class CdpEnvironmentBindingTest {

    private static final String QUEUE_URL =
        "https://sqs.eu-west-2.amazonaws.com/332499610595/trade_imports_animals_eu_notifications_gateway.fifo";
    private static final String DLQ_URL =
        "https://sqs.eu-west-2.amazonaws.com/332499610595/trade_imports_animals_eu_notifications_gateway-deadletter.fifo";
    private static final String DLQ_ARN =
        "arn:aws:sqs:eu-west-2:332499610595:trade_imports_animals_eu_notifications_gateway-deadletter.fifo";
    private static final String CONNECTION_STRING =
        "Endpoint=sb://pims.servicebus.windows.net/;SharedAccessKeyName=send;SharedAccessKey=c2VuZA==;EntityPath=events";

    @Configuration
    @EnableConfigurationProperties({NotificationSqsConfig.class, AzureServiceBusConfig.class})
    @Import(ProxyConfig.class)
    static class CdpBoundConfiguration {
    }

    private final ApplicationContextRunner defaultProfile = new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(CdpBoundConfiguration.class)
        .withPropertyValues(
            "NOTIFICATION_SQS_FIFO_QUEUE_URL=" + QUEUE_URL,
            "NOTIFICATION_SQS_DLQ_URL=" + DLQ_URL,
            "NOTIFICATION_SQS_DLQ_ARN=" + DLQ_ARN,
            "AZURE_SERVICE_BUS_CONNECTION_STRING=" + CONNECTION_STRING,
            "HTTP_PROXY=http://localhost:3128");

    @Test
    void defaultProfile_takesTheQueueUrlDlqUrlAndDlqArnWholeFromTheCdpVariables() {
        defaultProfile.run(context -> {
            assertThat(context.getEnvironment().getActiveProfiles()).isEmpty();
            NotificationSqsConfig sqs = context.getBean(NotificationSqsConfig.class);
            assertThat(sqs.queueUrl()).isEqualTo(QUEUE_URL);
            assertThat(sqs.dlqUrl()).isEqualTo(DLQ_URL);
            assertThat(sqs.dlqArn()).isEqualTo(DLQ_ARN);
        });
    }

    @Test
    void defaultProfile_sendsToServiceBusOverWebSocketsThroughTheCdpProxy() {
        defaultProfile.run(context -> {
            AzureServiceBusConfig serviceBus = context.getBean(AzureServiceBusConfig.class);
            assertThat(serviceBus.connectionString()).isEqualTo(CONNECTION_STRING);
            assertThat(serviceBus.transportType()).isEqualTo(AmqpTransportType.AMQP_WEB_SOCKETS);
            assertThat(context.getBean(ProxyConfig.class).serviceBusProxyOptions()).isPresent();
        });
    }

    @Test
    void defaultProfile_withNoQueueVariables_refusesToBindTheQueueUrlDlqUrlAndDlqArn() {
        new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(CdpBoundConfiguration.class)
            .withPropertyValues("AZURE_SERVICE_BUS_CONNECTION_STRING=" + CONNECTION_STRING)
            .run(context -> assertThat(context.getStartupFailure())
                .rootCause()
                .isInstanceOfSatisfying(BindValidationException.class, refusal -> {
                    assertThat(refusal.getValidationErrors().getName()).hasToString("aws.sqs.notification");
                    assertThat(refusal.getValidationErrors().getAllErrors())
                        .map(error -> ((FieldError) error).getField())
                        .containsExactlyInAnyOrder("queueUrl", "dlqUrl", "dlqArn");
                }));
    }
}
