package com.weavo.ingestion.job;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 커밋된 결과만 발행한다. 재발행에도 처음 기록한 event_id와 본문을 그대로 쓴다. */
@Service
public class ResultOutbox {
  private record Pending(UUID event, String body) {}

  private final JdbcClient db;
  private final TransactionTemplate transactions;
  private final ResultQueue queue;

  public ResultOutbox(JdbcClient db, TransactionTemplate transactions, ResultQueue queue) {
    this.db = db;
    this.transactions = transactions;
    this.queue = queue;
  }

  void append(UUID job, String type, ObjectNode payload) {
    var event = UUID.randomUUID();
    var message =
        JsonMapper.shared()
            .createObjectNode()
            .put("format_version", 1)
            .put("event_type", type)
            .put("event_id", event.toString())
            .put("job_id", job.toString())
            .put("occurred_at", Instant.now().toString());
    message.set("payload", payload);
    db.sql(
            "INSERT INTO result_outbox(event_id,job_id,message_type,payload) VALUES (?,?,?,CAST(? AS jsonb))")
        .params(event, job, type, message.toString())
        .update();
  }

  void republish(UUID job) {
    db.sql("UPDATE result_outbox SET published_at=NULL WHERE job_id=?").param(job).update();
  }

  /** 전송이 실패하면 발행 표시도 롤백해 다음 주기에 같은 결과를 보낸다. */
  public boolean publishNext() {
    return Boolean.TRUE.equals(
        transactions.execute(tx -> {
          var pending =
              db.sql(
                      """
                      SELECT event_id,payload::text AS body FROM result_outbox
                      WHERE published_at IS NULL LIMIT 1 FOR UPDATE SKIP LOCKED
                      """)
                  .query((row, n) ->
                      new Pending(row.getObject("event_id", UUID.class), row.getString("body")))
                  .optional();
          if (pending.isEmpty()) return false;
          queue.send(pending.get().body());
          db.sql("UPDATE result_outbox SET published_at=clock_timestamp() WHERE event_id=?")
              .param(pending.get().event())
              .update();
          return true;
        }));
  }
}
