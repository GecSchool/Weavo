package com.weavo.worker.infrastructure;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

/** LocalStack clients for Spring services. Queue consumption starts only in a consumer. */
@Configuration(proxyBeanMethods = false)
@Profile("local")
public class LocalAwsConfiguration {
  private final URI endpoint;
  private final Region region;
  private final StaticCredentialsProvider credentials =
      StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));

  public LocalAwsConfiguration(
      @Value("${weavo.aws.endpoint}") URI endpoint, @Value("${weavo.aws.region}") String region) {
    this.endpoint = endpoint;
    this.region = Region.of(region);
  }

  @Bean
  public SqsClient sqsClient() {
    return SqsClient.builder()
        .region(region)
        .endpointOverride(endpoint)
        .credentialsProvider(credentials)
        .build();
  }

  @Bean
  public S3Client s3Client() {
    return S3Client.builder()
        .region(region)
        .endpointOverride(endpoint)
        .forcePathStyle(true)
        .credentialsProvider(credentials)
        .build();
  }
}
