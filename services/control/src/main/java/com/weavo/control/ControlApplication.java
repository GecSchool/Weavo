package com.weavo.control;

import com.weavo.worker.infrastructure.LocalAwsConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import(LocalAwsConfiguration.class)
public class ControlApplication {

  public static void main(String[] args) {
    SpringApplication.run(ControlApplication.class, args);
  }
}
