package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.messaging.servicebus.ServiceBusSenderClient;
import io.floci.testcontainers.FlociContainer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.ProxySelector;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesResponse;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

@DirtiesContext
class SqsThroughCdpProxyIT extends IntegrationBase {

    private static final String AWS_REGION = "eu-west-2";
    private static final String FLOCI_TLS_HOST = "localhost.floci.io";
    private static final int HTTPS_PORT = 443;
    private static final int SQUID_PORT = 3128;
    private static final String QUEUE_NAME = "trade_imports_animals_eu_notifications_gateway.fifo";
    private static final char[] TRUST_STORE_PASSWORD = "changeit".toCharArray();
    private static final List<String> JVM_PROXY_PROPERTIES =
        List.of("http.proxyHost", "http.proxyPort", "https.proxyHost", "https.proxyPort");
    private static final List<String> JVM_TRUST_STORE_PROPERTIES = List.of(
        "javax.net.ssl.trustStore", "javax.net.ssl.trustStorePassword", "javax.net.ssl.trustStoreType");

    private static final Network NETWORK = Network.newNetwork();

    @SuppressWarnings("resource")
    private static final FlociContainer FLOCI = new FlociContainer(
        DockerImageName.parse("floci/floci:latest"))
        .withRegion(AWS_REGION)
        .withTlsConfig(tls -> tls.enabled(true).selfSigned(true).awsHttpsPort(HTTPS_PORT))
        .withNetwork(NETWORK)
        .withNetworkAliases(FLOCI_TLS_HOST);

    @SuppressWarnings("resource")
    private static final GenericContainer<?> SQUID = new GenericContainer<>(
        DockerImageName.parse("ubuntu/squid:latest"))
        .withNetwork(NETWORK)
        .withExposedPorts(SQUID_PORT)
        .withCopyToContainer(Transferable.of("""
            http_port 3128
            http_access allow all
            cache deny all
            access_log stdio:/var/log/squid/access.log
            """), "/etc/squid/squid.conf")
        .waitingFor(Wait.forLogMessage(".*Accepting HTTP Socket connections.*", 1));

    private static final ProxySelector JVM_DEFAULT_PROXY_SELECTOR = ProxySelector.getDefault();

    private static final String QUEUE_URL;

    static {
        Startables.deepStart(FLOCI, SQUID).join();
        trustOnlyCertificatesIssuedBy(FLOCI.getTlsCertificate());
        QUEUE_URL = createQueue();
    }

    @DynamicPropertySource
    static void registerCdpAwsPath(DynamicPropertyRegistry registry) {
        registry.add("aws.sqs.notification.queue-url", () -> QUEUE_URL);
        registry.add("app.aws.endpoint-override", () -> "https://" + FLOCI_TLS_HOST);
        registry.add("app.aws.access-key-id", FLOCI::getAccessKey);
        registry.add("app.aws.secret-access-key", FLOCI::getSecretKey);
        registry.add("cdp.proxyUrl",
            () -> "http://%s:%d".formatted(SQUID.getHost(), SQUID.getMappedPort(SQUID_PORT)));
    }

    @AfterAll
    static void restoreJvmNetworking() {
        JVM_PROXY_PROPERTIES.forEach(System::clearProperty);
        JVM_TRUST_STORE_PROPERTIES.forEach(System::clearProperty);
        ProxySelector.setDefault(JVM_DEFAULT_PROXY_SELECTOR);
    }

    @MockitoBean
    private ServiceBusSenderClient serviceBusSenderClient;

    @Autowired
    private SqsAsyncClient sqsAsyncClient;

    @Test
    void getQueueAttributes_shouldReturnTheQueueArn_whenSqsIsReachedOverHttpsThroughTheProxy() {
        GetQueueAttributesResponse response = sqsAsyncClient.getQueueAttributes(attributes -> attributes
                .queueUrl(QUEUE_URL)
                .attributeNames(QueueAttributeName.QUEUE_ARN))
            .join();

        assertThat(response.attributes().get(QueueAttributeName.QUEUE_ARN)).endsWith(":" + QUEUE_NAME);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
            assertThat(squidAccessLog().lines()).anyMatch(line ->
                line.contains("TCP_TUNNEL/200") && line.contains("CONNECT " + FLOCI_TLS_HOST + ":" + HTTPS_PORT)));
    }

    private static String squidAccessLog() throws IOException, InterruptedException {
        return SQUID.execInContainer("cat", "/var/log/squid/access.log").getStdout();
    }

    private static String createQueue() {
        try (SqsClient sqs = SqsClient.builder()
                .endpointOverride(URI.create(FLOCI.getEndpoint()))
                .credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(FLOCI.getAccessKey(), FLOCI.getSecretKey())))
                .region(Region.of(AWS_REGION))
                .build()) {
            return sqs.createQueue(queue -> queue
                    .queueName(QUEUE_NAME)
                    .attributes(Map.of(QueueAttributeName.FIFO_QUEUE, "true")))
                .queueUrl();
        }
    }

    private static void trustOnlyCertificatesIssuedBy(String caPem) {
        try {
            KeyStore trustStore = KeyStore.getInstance("PKCS12");
            trustStore.load(null, null);
            trustStore.setCertificateEntry("floci-local-ca", CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(caPem.getBytes(StandardCharsets.US_ASCII))));
            Path trustStoreFile = Files.createTempFile("floci-local-ca", ".p12");
            trustStoreFile.toFile().deleteOnExit();
            try (OutputStream out = Files.newOutputStream(trustStoreFile)) {
                trustStore.store(out, TRUST_STORE_PASSWORD);
            }
            System.setProperty("javax.net.ssl.trustStore", trustStoreFile.toString());
            System.setProperty("javax.net.ssl.trustStorePassword", new String(TRUST_STORE_PASSWORD));
            System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
