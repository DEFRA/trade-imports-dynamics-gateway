package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import io.floci.testcontainers.FlociContainer;
import java.net.URI;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.SqsAsyncClientBuilder;
import software.amazon.awssdk.services.sqs.SqsClient;

public final class FlociSqsClients {

  private FlociSqsClients() {}

  public static SqsClient syncClient(FlociContainer floci, String region) {
    return SqsClient.builder()
        .httpClientBuilder(UrlConnectionHttpClient.builder())
        .endpointOverride(URI.create(floci.getEndpoint()))
        .region(Region.of(region))
        .credentialsProvider(credentialsOf(floci))
        .build();
  }

  public static SqsAsyncClientBuilder asyncClientBuilder(FlociContainer floci, String region) {
    return SqsAsyncClient.builder()
        .httpClientBuilder(NettyNioAsyncHttpClient.builder())
        .endpointOverride(URI.create(floci.getEndpoint()))
        .region(Region.of(region))
        .credentialsProvider(credentialsOf(floci));
  }

  private static StaticCredentialsProvider credentialsOf(FlociContainer floci) {
    return StaticCredentialsProvider.create(
        AwsBasicCredentials.create(floci.getAccessKey(), floci.getSecretKey()));
  }
}
