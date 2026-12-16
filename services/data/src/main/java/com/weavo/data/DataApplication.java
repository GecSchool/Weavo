package com.weavo.data;

import com.weavo.http.ApiExceptionHandler;
import com.weavo.http.WebApiSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({WebApiSecurity.class, ApiExceptionHandler.class})
public class DataApplication {

  public static void main(String[] args) {
    SpringApplication.run(DataApplication.class, args);
  }
}
