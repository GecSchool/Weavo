package com.weavo.ingestion.dataset;

import com.weavo.ingestion.job.Command;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.job.ReceiptService.Outcome;
import com.weavo.ingestion.job.Rejected;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 프로젝트의 데이터와 키를 지운다. 쓰기 차단 상태와 처리 기록은 늦은 작업을 막기 위해 남긴다. */
@Service
public class ProjectDeletionService {
  private final JdbcClient db;
  private final ReceiptService receipts;

  public ProjectDeletionService(JdbcClient db, ReceiptService receipts) {
    this.db = db;
    this.receipts = receipts;
  }

  /** 기록이 없는 프로젝트도 차단 상태를 만들어 늦은 최초 변경이 다시 만들지 못하게 한다. */
  public void delete(Command command) {
    receipts.process(
        command,
        true,
        project -> {
          var result =
              JsonMapper.shared().createObjectNode().put("project_id", project.id().toString());
          boolean succeeded = Rejected.capture(result, () -> erase(project.id()));
          return new Outcome(
              "PROJECT_DELETE", null, null, succeeded, "project-data.deleted", result);
        });
  }

  private void erase(UUID project) {
    db.sql(
            """
            UPDATE project_data_state SET write_state='DELETED',active_schema_version=NULL,
                schema_metadata_revision=NULL,open_change_job_id=NULL WHERE project_id=?
            """)
        .param(project)
        .update();
    for (String table :
        List.of(
            "api_key",
            "record",
            "schema_field",
            "project_schema",
            "change_guard",
            "source_write_guard")) {
      db.sql("DELETE FROM " + table + " WHERE project_id=?").param(project).update();
    }
  }
}
