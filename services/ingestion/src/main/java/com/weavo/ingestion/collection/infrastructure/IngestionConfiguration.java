package com.weavo.ingestion.collection.infrastructure;

import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.FieldValueProcessor.ParserUnavailable;
import com.weavo.extraction.infrastructure.IsolatedParserClient;
import java.net.URI;
import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods = false)
class IngestionConfiguration {
  private static final Duration PARSER_BUDGET = Duration.ofSeconds(20);

  @Bean
  @Profile("!local & !test")
  S3Client ingestionS3Client() {
    return S3Client.create();
  }

  /** 주소가 없어도 조회 API는 켜지게 하고, 파서가 필요한 적재만 기술 실패로 남긴다. */
  @Bean
  FieldValueProcessor.Parser isolatedParser(
      @Value("${WEAVO_PARSER_URL:}") String url, @Value("${WEAVO_PARSER_TOKEN:}") String token) {
    if (url.isBlank() || token.isBlank()) {
      LoggerFactory.getLogger(IngestionConfiguration.class).warn("Parser is not configured");
      return (code, values) -> {
        throw new ParserUnavailable("NOT_CONFIGURED");
      };
    }
    var client = new IsolatedParserClient(URI.create(url), token);
    return (code, values) -> {
      long deadline = System.nanoTime() + PARSER_BUDGET.toNanos();
      return client.parse(
          code,
          values,
          () -> {},
          () -> Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
    };
  }
}
