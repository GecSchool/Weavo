package com.weavo.ingestion;

import com.weavo.http.ApiExceptionHandler;
import com.weavo.worker.infrastructure.LocalAwsConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({LocalAwsConfiguration.class, ApiExceptionHandler.class})
public class IngestionApplication {

  public static void main(String[] args) {
    SpringApplication.run(IngestionApplication.class, args);
  }
}
