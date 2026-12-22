package com.weavo.ingestion.collection.infrastructure;

import com.weavo.ingestion.collection.application.ArtifactStore;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

@Component
class S3ArtifactStore implements ArtifactStore {
  private static final Duration TIMEOUT = Duration.ofSeconds(20);
  private final ObjectProvider<S3Client> clients;
  private final String bucket;

  S3ArtifactStore(
      ObjectProvider<S3Client> clients,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:}}") String bucket) {
    this.clients = clients;
    this.bucket = bucket;
  }

  @Override
  public String bucket() {
    return bucket;
  }

  @Override
  public Optional<String> read(String key) {
    try {
      return Optional.of(
          clients
              .getObject()
              .getObjectAsBytes(r ->
                  r.bucket(bucket).key(key).overrideConfiguration(o -> o.apiCallTimeout(TIMEOUT)))
              .asUtf8String());
    } catch (NoSuchKeyException missing) {
      return Optional.empty();
    }
  }

  @Override
  public void writeJson(String key, String body) {
    clients
        .getObject()
        .putObject(
            r ->
                r.bucket(bucket)
                    .key(key)
                    .contentType("application/json")
                    .overrideConfiguration(o -> o.apiCallTimeout(TIMEOUT)),
            RequestBody.fromString(body));
  }
}
