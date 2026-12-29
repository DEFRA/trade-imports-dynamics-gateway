package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.core.amqp.AmqpTransportType;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import uk.gov.defra.cdp.dynamicsgateway.configuration.AzureServiceBusClientConfig;
import uk.gov.defra.cdp.dynamicsgateway.configuration.AzureServiceBusConfig;
import uk.gov.defra.cdp.dynamicsgateway.configuration.CdpConfig;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.ContainerImages;

class ServiceBusThroughCdpProxyIT {

    private static final String NAMESPACE_HOST = "dynamics-gateway-proxy-test.servicebus.windows.net";
    private static final String CONNECTION_STRING = "Endpoint=sb://" + NAMESPACE_HOST
        + "/;SharedAccessKeyName=send;SharedAccessKey=c2VuZA==;EntityPath=notifications";
    private static final int SQUID_PORT = 3128;

    @SuppressWarnings("resource")
    private static final GenericContainer<?> SQUID = new GenericContainer<>(
        ContainerImages.named("squid"))
        .withExposedPorts(SQUID_PORT)
        .withCopyToContainer(Transferable.of("""
            http_port 3128
            http_access allow all
            cache deny all
            access_log stdio:/var/log/squid/access.log
            """), "/etc/squid/squid.conf")
        .waitingFor(Wait.forLogMessage(".*Accepting HTTP Socket connections.*", 1));

    static {
        SQUID.start();
    }

    @Test
    void sendMessage_overWebSockets_opensATunnelToTheNamespaceOnPort443ThroughTheProxy() {
        String proxyUrl = "http://%s:%d".formatted(SQUID.getHost(), SQUID.getMappedPort(SQUID_PORT));
        ServiceBusSenderClient sender = new AzureServiceBusClientConfig().serviceBusSenderClient(
            new AzureServiceBusConfig(CONNECTION_STRING, AmqpTransportType.AMQP_WEB_SOCKETS),
            new CdpConfig(null, null, null, null, proxyUrl));

        CompletableFuture<Void> send =
            CompletableFuture.runAsync(() -> sender.sendMessage(new ServiceBusMessage("{}")));
        try {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(squidAccessLog().lines())
                    .anyMatch(line -> line.contains("CONNECT " + NAMESPACE_HOST + ":443")));
        } finally {
            send.cancel(true);
            sender.close();
        }
    }

    private static String squidAccessLog() throws IOException, InterruptedException {
        return SQUID.execInContainer("cat", "/var/log/squid/access.log").getStdout();
    }
}
