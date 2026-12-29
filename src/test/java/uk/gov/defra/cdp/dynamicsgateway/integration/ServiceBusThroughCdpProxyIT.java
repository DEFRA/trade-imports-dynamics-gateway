package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.core.amqp.AmqpTransportType;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import uk.gov.defra.cdp.dynamicsgateway.configuration.AzureServiceBusClientConfig;
import uk.gov.defra.cdp.dynamicsgateway.configuration.AzureServiceBusConfig;
import uk.gov.defra.cdp.dynamicsgateway.configuration.ProxyConfig;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.SquidProxy;

class ServiceBusThroughCdpProxyIT {

    private static final String NAMESPACE_HOST = "dynamics-gateway-proxy-test.servicebus.windows.net";
    private static final String CONNECTION_STRING = "Endpoint=sb://" + NAMESPACE_HOST
        + "/;SharedAccessKeyName=send;SharedAccessKey=c2VuZA==;EntityPath=notifications";

    private static final GenericContainer<?> SQUID = SquidProxy.container();

    static {
        SQUID.start();
    }

    @Test
    void sendMessage_overWebSockets_opensATunnelToTheNamespaceOnPort443ThroughTheProxy() {
        ServiceBusSenderClient sender = new AzureServiceBusClientConfig().serviceBusSenderClient(
            new AzureServiceBusConfig(CONNECTION_STRING, AmqpTransportType.AMQP_WEB_SOCKETS),
            new ProxyConfig(SquidProxy.url(SQUID)));

        CompletableFuture<Void> send =
            CompletableFuture.runAsync(() -> sender.sendMessage(new ServiceBusMessage("{}")));
        try {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(SquidProxy.accessLog(SQUID).lines())
                    .anyMatch(line -> line.contains("CONNECT " + NAMESPACE_HOST + ":443")));
        } finally {
            send.cancel(true);
            sender.close();
        }
    }
}
