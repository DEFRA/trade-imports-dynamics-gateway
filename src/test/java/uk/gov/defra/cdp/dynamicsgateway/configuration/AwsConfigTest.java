package uk.gov.defra.cdp.dynamicsgateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import uk.gov.defra.cdp.dynamicsgateway.metrics.SqsCallRecorder;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.ExternalCallRecorders;

class AwsConfigTest {

    private static final SqsCallRecorder SQS_CALL_RECORDER =
        new SqsCallRecorder(ExternalCallRecorders.discarding());
    private static final String REGION = "eu-west-2";
    private static final String ENDPOINT = "http://localhost:4566";
    private static final String ACCESS_KEY = "test-access-key";
    private static final String SECRET_KEY = "test-secret-key";

    @Test
    void sqsAsyncClient_usesDefaultCredentialsAndNoEndpointOverride_whenNoneAreConfigured() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(null, null, null), new ProxyConfig(""));

        try (SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER)) {
            assertThat(client.serviceClientConfiguration().credentialsProvider())
                .isInstanceOf(DefaultCredentialsProvider.class);
            assertThat(client.serviceClientConfiguration().endpointOverride()).isEmpty();
        }
    }

    @Test
    void sqsAsyncClient_usesStaticCredentialsAndTheEndpointOverride_whenBothAreConfigured() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(ENDPOINT, ACCESS_KEY, SECRET_KEY), new ProxyConfig(""));

        try (SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER)) {
            assertThat(client.serviceClientConfiguration().credentialsProvider())
                .isInstanceOf(StaticCredentialsProvider.class);
            assertThat(client.serviceClientConfiguration().endpointOverride())
                .contains(URI.create(ENDPOINT));
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
        "NULL, test-secret-key",
        "'', test-secret-key",
        "test-access-key, NULL",
        "test-access-key, ''"
    })
    void sqsAsyncClient_usesDefaultCredentials_whenTheEndpointIsSetButAStaticCredentialIsMissing(
            String accessKey, String secretKey) {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(ENDPOINT, accessKey, secretKey), new ProxyConfig(""));

        try (SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER)) {
            assertThat(client.serviceClientConfiguration().credentialsProvider())
                .isInstanceOf(DefaultCredentialsProvider.class);
        }
    }

    @Test
    void sqsAsyncClient_withEndpointOverride_logsTheEndpointOnce() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(ENDPOINT, ACCESS_KEY, SECRET_KEY), new ProxyConfig(""));

        List<ILoggingEvent> lines = loggedBy(AwsConfig.class, Level.INFO,
            () -> awsConfig.sqsAsyncClient(SQS_CALL_RECORDER).close());

        assertOneLineWithFields(
            lines,
            Level.INFO,
            "Using SQS endpoint override",
            Map.of("tenant.message", "endpoint " + ENDPOINT));
    }

    @Test
    void sqsAsyncClient_shouldRecordEveryCallThroughTheSqsCallRecorder() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(null, null, null), new ProxyConfig(""));

        try (SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER)) {
            assertThat(client.serviceClientConfiguration().overrideConfiguration().executionInterceptors())
                .contains(SQS_CALL_RECORDER);
        }
    }
}
