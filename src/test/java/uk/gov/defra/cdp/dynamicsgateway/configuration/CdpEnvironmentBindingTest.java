package uk.gov.defra.cdp.dynamicsgateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.amqp.AmqpTransportType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class CdpEnvironmentBindingTest {

    private static final String CDP_QUEUE_URL =
        "https://sqs.eu-west-2.amazonaws.com/332499610595/trade_imports_animals_eu_notifications_gateway";
    private static final String CDP_QUEUE_ARN =
        "arn:aws:sqs:eu-west-2:332499610595:trade_imports_animals_eu_notifications_gateway";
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
            "NOTIFICATION_SQS_QUEUE_URL=" + CDP_QUEUE_URL,
            "NOTIFICATION_SQS_ARN=" + CDP_QUEUE_ARN,
            "AZURE_SERVICE_BUS_CONNECTION_STRING=" + CONNECTION_STRING,
            "HTTP_PROXY=http://localhost:3128");

    @Test
    void defaultProfile_resolvesTheFifoQueueAndItsDeadLetterQueueFromTheCdpQueueVariables() {
        defaultProfile.run(context -> {
            assertThat(context.getEnvironment().getActiveProfiles()).isEmpty();
            NotificationSqsConfig sqs = context.getBean(NotificationSqsConfig.class);
            assertThat(sqs.queueUrl()).isEqualTo(
                "https://sqs.eu-west-2.amazonaws.com/332499610595/trade_imports_animals_eu_notifications_gateway.fifo");
            assertThat(sqs.dlqUrl()).isEqualTo(
                "https://sqs.eu-west-2.amazonaws.com/332499610595/trade_imports_animals_eu_notifications_gateway-deadletter.fifo");
            assertThat(sqs.dlqArn()).isEqualTo(
                "arn:aws:sqs:eu-west-2:332499610595:trade_imports_animals_eu_notifications_gateway-deadletter.fifo");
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
}
