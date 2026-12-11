package uk.gov.defra.cdp.dynamicsgateway.configuration;

import java.net.URI;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.retry.RetryMode;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import io.awspring.cloud.sqs.config.SqsMessageListenerContainerFactory;
import io.micrometer.core.instrument.MeterRegistry;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.SqsAsyncClientBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;
import uk.gov.defra.cdp.dynamicsgateway.metrics.SqsCallRecorder;
import uk.gov.defra.cdp.dynamicsgateway.notification.NotificationErrorHandler;

@Slf4j
@Configuration
@EnableConfigurationProperties(NotificationSqsConfig.class)
public class AwsConfig {

    private final String region;
    private final AppAwsConfig appAwsConfig;

    public AwsConfig(
        @Value("${aws.region}") String region,
        AppAwsConfig appAwsConfig) {
        this.region = region;
        this.appAwsConfig = appAwsConfig;
    }

    @Bean
    public SqsAsyncClient sqsAsyncClient(SqsCallRecorder sqsCallRecorder) {
        SqsAsyncClientBuilder builder = SqsAsyncClient.builder()
            .region(Region.of(region))
            .credentialsProvider(resolveCredentialsProvider())
            .overrideConfiguration(c -> c
                .retryStrategy(RetryMode.ADAPTIVE_V2)
                .apiCallTimeout(Duration.ofSeconds(30))
                .addExecutionInterceptor(sqsCallRecorder));
        if (hasEndpointOverride()) {
            LogFields.withTenantMessage(
                    log.atInfo(), NamedValuesText.of("endpoint", appAwsConfig.endpointOverride()))
                .log("Using SQS endpoint override");
            builder.endpointOverride(URI.create(appAwsConfig.endpointOverride()));
        }
        return builder.build();
    }

    @Bean
    public SqsMessageListenerContainerFactory<Object> defaultSqsListenerContainerFactory(
            SqsAsyncClient sqsAsyncClient,
            NotificationSqsConfig sqsConfig,
            MeterRegistry meterRegistry) {
        return SqsMessageListenerContainerFactory.builder()
            .configure(options -> options
                .maxConcurrentMessages(sqsConfig.maxMessages())
                .maxMessagesPerPoll(sqsConfig.maxMessages())
                .pollTimeout(Duration.ofSeconds(sqsConfig.waitTimeSeconds())))
            .sqsAsyncClient(sqsAsyncClient)
            .errorHandler(new NotificationErrorHandler(meterRegistry))
            .build();
    }

    @Bean
    public S3Client s3Client() {
        S3ClientBuilder builder = S3Client.builder()
            .region(Region.of(region))
            .credentialsProvider(resolveCredentialsProvider())
            .overrideConfiguration(c -> c
                .retryStrategy(RetryMode.ADAPTIVE_V2)
                .apiCallTimeout(Duration.ofSeconds(30))
                .apiCallAttemptTimeout(Duration.ofSeconds(10)));
        applyEndpointOverride(builder);
        return builder.build();
    }

    private boolean hasEndpointOverride() {
        return appAwsConfig.endpointOverride() != null
            && !appAwsConfig.endpointOverride().isBlank();
    }

    private boolean hasStaticCredentials() {
        return appAwsConfig.accessKeyId() != null
            && !appAwsConfig.accessKeyId().isBlank()
            && appAwsConfig.secretAccessKey() != null
            && !appAwsConfig.secretAccessKey().isBlank();
    }

    private AwsCredentialsProvider resolveCredentialsProvider() {
        if (hasEndpointOverride() && hasStaticCredentials()) {
            return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(appAwsConfig.accessKeyId(), appAwsConfig.secretAccessKey()));
        }
        if (hasEndpointOverride()) {
            log.warn("APP_AWS_ENDPOINT_OVERRIDE is set but static credentials are absent — falling back to DefaultCredentialsProvider");
        }
        return DefaultCredentialsProvider.builder().build();
    }

    private void applyEndpointOverride(S3ClientBuilder builder) {
        if (!hasEndpointOverride()) {
            return;
        }
        LogFields.withTenantMessage(
                log.atInfo(), NamedValuesText.of("endpoint", appAwsConfig.endpointOverride()))
            .log("Using S3 endpoint override");
        builder.endpointOverride(URI.create(appAwsConfig.endpointOverride()))
            .serviceConfiguration(S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .build());
    }
}
