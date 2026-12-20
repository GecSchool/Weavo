package com.weavo.ingestion.job;

import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

/** 업무 변경, 처리 기록, 결과 Outbox를 프로젝트 행 잠금 아래 한 트랜잭션으로 확정한다. */
@Service
public class ReceiptService {
  private static final Logger LOG = LoggerFactory.getLogger(ReceiptService.class);

  /** 잠근 프로젝트의 상태. 아직 기록이 없는 프로젝트면 작업에 null을 넘긴다. */
  public record Project(UUID id, Integer activeVersion, long revision, String writeState) {
    public boolean writable() {
      return "ACTIVE".equals(writeState);
    }

    public Long publicRevision() {
      return activeVersion == null ? null : revision;
    }
  }

  public record Outcome(
      String operation,
      UUID changeJobId,
      Integer schemaVersion,
      boolean succeeded,
      String eventType,
      ObjectNode payload) {}

  /** 같은 job_id에 다른 본문이 왔다. 기존 결과를 재사용하지 않고 수신도 확정하지 않는다. */
  public static final class RequestChanged extends RuntimeException {}

  private final JdbcClient db;
  private final TransactionTemplate transactions;
  private final ResultOutbox outbox;

  public ReceiptService(JdbcClient db, TransactionTemplate transactions, ResultOutbox outbox) {
    this.db = db;
    this.transactions = transactions;
    this.outbox = outbox;
  }

  /** 정상 반환하면 메시지를 지워도 된다. 예외면 아무것도 남지 않으므로 재전달을 기다린다. */
  public void process(Command command, boolean createProject, Function<Project, Outcome> work) {
    transactions.executeWithoutResult(tx -> {
      if (createProject) {
        db.sql(
                "INSERT INTO project_data_state(project_id,write_state) VALUES (?,'ACTIVE') ON CONFLICT DO NOTHING")
            .param(command.projectId())
            .update();
      }
      var project =
          db.sql(
                  "SELECT active_schema_version,dataset_revision,write_state FROM project_data_state WHERE project_id=? FOR UPDATE")
              .param(command.projectId())
              .query((row, n) ->
                  new Project(
                      command.projectId(),
                      row.getObject("active_schema_version", Integer.class),
                      row.getLong("dataset_revision"),
                      row.getString("write_state")))
              .optional()
              .orElse(null);
      if (replay(command)) return;
      boolean expired =
          db.sql("SELECT ?::timestamptz <= clock_timestamp()")
              .param(command.expiresAt())
              .query(Boolean.class)
              .single();
      if (expired) {
        LOG.info("Command expired before start jobId={}", command.jobId());
        tx.setRollbackOnly();
        return;
      }
      record(command, work.apply(project));
    });
  }

  private boolean replay(Command command) {
    var recorded =
        db.sql("SELECT request_hash FROM ingestion_receipt WHERE job_id=?")
            .param(command.jobId())
            .query(String.class)
            .optional();
    if (recorded.isEmpty()) return false;
    if (!recorded.get().equals(command.requestHash())) throw new RequestChanged();
    outbox.republish(command.jobId());
    return true;
  }

  private void record(Command command, Outcome outcome) {
    db.sql(
            """
            INSERT INTO ingestion_receipt(job_id,project_id,change_job_id,schema_version,status,operation_or_mode,request_hash)
            VALUES (?,?,?,?,?,?,?)
            """)
        .params(
            command.jobId(),
            command.projectId(),
            outcome.changeJobId(),
            outcome.schemaVersion(),
            outcome.succeeded() ? "SUCCEEDED" : "FAILED",
            outcome.operation(),
            command.requestHash())
        .update();
    outbox.append(command.jobId(), outcome.eventType(), outcome.payload());
  }
}
