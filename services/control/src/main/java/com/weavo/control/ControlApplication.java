package com.weavo.control;

import com.weavo.control.access.ControlSecurity;
import com.weavo.http.ApiExceptionHandler;
import com.weavo.http.WebApiSecurity;
import com.weavo.worker.infrastructure.LocalAwsConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({
  LocalAwsConfiguration.class,
  WebApiSecurity.class,
  ControlSecurity.class,
  ApiExceptionHandler.class
})
public class ControlApplication {

  public static void main(String[] args) {
    SpringApplication.run(ControlApplication.class, args);
  }
}
