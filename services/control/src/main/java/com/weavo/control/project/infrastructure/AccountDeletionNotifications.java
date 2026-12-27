package com.weavo.control.project.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
public class AccountDeletionNotifications {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final RestClient auth;
  private final String token;

  public AccountDeletionNotifications(
      JdbcClient db,
      ObjectMapper json,
      @Value("${weavo.auth.origin}") URI origin,
      @Value("${weavo.service-token}") String token) {
    this.db = db;
    this.json = json;
    this.token = token;
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2))
                .build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    this.auth = RestClient.builder().baseUrl(origin.toString()).requestFactory(factory).build();
  }

  private record Notification(UUID job, UUID owner, String status) {}

  @Scheduled(fixedDelayString = "${weavo.jobs.account-notify-ms:5000}")
  public void sendDue() {
    if (token.isBlank()) return;
    for (int i = 0; i < 16; i++) if (!sendOne()) break;
  }

  public boolean sendOne() {
    var notification =
        db.sql(
                """
                WITH due AS (
                  SELECT d.job_id,j.status FROM account_deletion d JOIN job j USING(job_id)
                  WHERE d.notified_at IS NULL AND d.notify_after<=clock_timestamp() AND j.status IN ('SUCCEEDED','FAILED')
                  ORDER BY d.notify_after LIMIT 1 FOR UPDATE OF d SKIP LOCKED
                )
                UPDATE account_deletion d SET notify_after=clock_timestamp()+interval '30 seconds'
                FROM due WHERE d.job_id=due.job_id RETURNING d.job_id,d.owner_id,due.status
                """)
            .query((r, n) ->
                new Notification(
                    r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3)))
            .optional()
            .orElse(null);
    if (notification == null) return false;
    var body =
        json.createObjectNode()
            .put("owner_id", notification.owner().toString())
            .put("status", notification.status());
    if ("SUCCEEDED".equals(notification.status())) body.putNull("error");
    else
      body.putObject("error")
          .put("code", "PROJECT_DATA_DELETE_FAILED")
          .put("message", "일부 프로젝트를 정리하지 못했습니다.")
          .putObject("details");
    try {
      int status =
          auth.post()
              .uri("/internal/v1/account-deletions/{job}/complete", notification.job())
              .headers(headers -> headers.setBearerAuth(token))
              .contentType(MediaType.APPLICATION_JSON)
              .body(json.writeValueAsBytes(body))
              .exchange((request, response) -> response.getStatusCode().value());
      if (status == 204)
        db.sql("UPDATE account_deletion SET notified_at=clock_timestamp() WHERE job_id=?")
            .param(notification.job())
            .update();
    } catch (RestClientException unavailable) {
      // Keep the same completion notification available after a lost response.
    }
    return true;
  }
}
