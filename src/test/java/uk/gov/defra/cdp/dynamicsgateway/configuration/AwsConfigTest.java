package uk.gov.defra.cdp.dynamicsgateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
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
    void sqsAsyncClient_shouldBuild_whenNoEndpointOrStaticCredentials() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(null, null, null);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER);

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void sqsAsyncClient_shouldBuildWithStaticCredentialsAndEndpoint_whenConfigured() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(ENDPOINT, ACCESS_KEY, SECRET_KEY);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER);

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void sqsAsyncClient_withEndpointOverride_logsTheEndpointOnce() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(ENDPOINT, ACCESS_KEY, SECRET_KEY));

        List<ILoggingEvent> lines = loggedBy(AwsConfig.class, Level.INFO,
            () -> awsConfig.sqsAsyncClient(SQS_CALL_RECORDER).close());

        assertOneLineWithFields(
            lines,
            Level.INFO,
            "Using SQS endpoint override",
            Map.of("tenant.message", "endpoint " + ENDPOINT));
    }

    @Test
    void s3Client_withEndpointOverride_logsTheEndpointOnce() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(ENDPOINT, ACCESS_KEY, SECRET_KEY));

        List<ILoggingEvent> lines = loggedBy(AwsConfig.class, Level.INFO,
            () -> awsConfig.s3Client().close());

        assertOneLineWithFields(
            lines,
            Level.INFO,
            "Using S3 endpoint override",
            Map.of("tenant.message", "endpoint " + ENDPOINT));
    }

    @Test
    void sqsAsyncClient_shouldRecordEveryCallThroughTheSqsCallRecorder() {
        AwsConfig awsConfig = new AwsConfig(REGION, new AppAwsConfig(null, null, null));

        SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER);

        assertThat(client.serviceClientConfiguration().overrideConfiguration().executionInterceptors())
            .contains(SQS_CALL_RECORDER);
        client.close();
    }

    @Test
    void s3Client_shouldBuild_whenNoEndpointOrStaticCredentials() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(null, null, null);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        S3Client client = awsConfig.s3Client();

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void s3Client_shouldBuildWithDefaultCredentials_whenEndpointSetButAccessKeyIsNull() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(ENDPOINT, null, null);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        S3Client client = awsConfig.s3Client();

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void s3Client_shouldBuildWithDefaultCredentials_whenEndpointSetButAccessKeyIsBlank() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(ENDPOINT, "", SECRET_KEY);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        S3Client client = awsConfig.s3Client();

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void s3Client_shouldBuildWithDefaultCredentials_whenEndpointSetButSecretKeyIsBlank() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(ENDPOINT, ACCESS_KEY, "");
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        S3Client client = awsConfig.s3Client();

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void sqsAsyncClient_shouldBuildWithDefaultCredentials_whenEndpointSetButSecretKeyIsNull() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(ENDPOINT, ACCESS_KEY, null);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        SqsAsyncClient client = awsConfig.sqsAsyncClient(SQS_CALL_RECORDER);

        assertThat(client).isNotNull();
        client.close();
    }

    @Test
    void s3Client_shouldBuildWithStaticCredentials_whenEndpointAndBothStaticCredsAreSet() {
        AppAwsConfig appAwsConfig = new AppAwsConfig(ENDPOINT, ACCESS_KEY, SECRET_KEY);
        AwsConfig awsConfig = new AwsConfig(REGION, appAwsConfig);

        S3Client client = awsConfig.s3Client();

        assertThat(client).isNotNull();
        client.close();
    }
}
