package com.weavo.control.analysis.infrastructure;

import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class AnalysisObjects {
  private final ObjectProvider<S3Client> clients;
  private final String bucket;
  private final ObjectMapper json;

  public AnalysisObjects(
      ObjectProvider<S3Client> clients,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket,
      ObjectMapper json) {
    this.clients = clients;
    this.bucket = bucket;
    this.json = json;
  }

  public JsonNode read(JsonNode ref, String ownedKey) {
    if (!bucket.equals(ref.path("bucket").asString(""))
        || !ownedKey.equals(ref.path("key").asString("")))
      throw new IllegalArgumentException("Invalid analysis object reference");
    try (var stream = clients.getObject().getObject(r -> r.bucket(bucket).key(ownedKey))) {
      return json.readTree(stream);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
