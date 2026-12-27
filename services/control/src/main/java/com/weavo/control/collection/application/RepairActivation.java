package com.weavo.control.collection.application;

import com.weavo.control.collection.application.ManualDispatch.Mapping;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class RepairActivation {
  private static final Logger LOG = LoggerFactory.getLogger(RepairActivation.class);
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ManualExecution execution;
  private final ManualDispatch collections;
  private final CollectionInputs inputs;
  private final ConnectorSync sync;
  private final TransactionTemplate tx;

  public RepairActivation(
      JdbcClient db,
      ObjectMapper json,
      ManualExecution execution,
      ManualDispatch collections,
      CollectionInputs inputs,
      ConnectorSync sync,
      TransactionTemplate tx) {
    this.db = db;
    this.json = json;
    this.execution = execution;
    this.collections = collections;
    this.inputs = inputs;
    this.sync = sync;
    this.tx = tx;
  }

  private record Repair(
      UUID job,
      UUID analysis,
      UUID link,
      boolean synced,
      int revision,
      JsonNode navigation,
      JsonNode baselines,
      JsonNode candidate,
      boolean current) {}

  private record Plan(Repair repair, List<Mapping> targets, Map<UUID, JsonNode> baselines) {}

  private record Link(UUID project, UUID link, int revision, boolean pending, boolean passed) {}

  public boolean dispatch(UUID source) {
    if (Boolean.TRUE.equals(tx.execute(t -> sync.dispatchChange(source)))) return true;
    var plan = tx.execute(t -> plan(source));
    if (plan == null) return false;
    Map<UUID, Input> data;
    try {
      data =
          inputs.load(
              source, plan.targets().stream().map(r -> new Target(r.project(), r.link())).toList());
    } catch (RuntimeException unavailable) {
      LOG.warn(
          "Deferring recovery for source {} ({})", source, unavailable.getClass().getSimpleName());
      return false;
    }
    return Boolean.TRUE.equals(
        tx.execute(t -> {
          if (!plan.equals(plan(source)) || data.size() != plan.targets().size()) return false;
          for (var target : plan.targets()) {
            var input = data.get(target.link());
            if (input == null) return false;
            var base = plan.baselines().get(target.link());
            if (input.version() != base.get("schema_version").intValue()
                || !input.schema().equals(base.get("schema"))) {
              stale(plan.repair());
              return false;
            }
          }
          return apply(source, plan, data);
        }));
  }

  private Plan plan(UUID source) {
    execution.lock(source);
    if (execution.busyCollection(source) != null) return null;
    var repair =
        db.sql(
                """
                SELECT d.analysis_job_id,a.analysis_id,d.project_source_id,d.status='SYNCED',d.navigation_revision,
                   sh.list_navigation_rules,o.payload->'payload'->'recovery_baselines',a.candidate_settings,
                   (sh.status='ACTIVE' AND sh.navigation_revision=d.navigation_revision AND i.resolved_at IS NULL
                    AND i.evidence->>'collection_job_id'=d.collection_job_id::text
                    AND i.evidence->>'source_job_id'=d.source_job_id::text
                    AND j.status='SUCCEEDED' AND j.accepted_event_id IS NOT NULL
                    AND a.status='READY' AND a.current_revision=1 AND a.source_id=d.source_id
                    AND a.mode=CASE WHEN d.project_source_id IS NULL THEN 'REPAIR_NAVIGATION' ELSE 'REPAIR_CONNECTOR' END)
                FROM source_repair d JOIN job j ON j.job_id=d.analysis_job_id
                JOIN analysis a ON a.analysis_id=j.analysis_id
                JOIN source_issue i ON i.issue_id=d.issue_id
                JOIN shared_source sh ON sh.source_id=d.source_id
                JOIN outbox o ON o.job_id=j.job_id AND o.message_type='analysis.execute'
                WHERE d.change_job_id IS NULL AND d.source_id=? AND d.status IN ('VERIFIED','SYNCED') AND d.recovery_job_id IS NULL
                FOR UPDATE OF d,i,a
                """)
            .param(source)
            .query((r, n) ->
                new Repair(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getBoolean(4),
                    r.getInt(5),
                    json.readTree(r.getString(6)),
                    json.readTree(r.getString(7)),
                    json.readTree(r.getString(8)),
                    r.getBoolean(9)))
            .optional()
            .orElse(null);
    if (repair == null) return null;
    if (!repair.current()) return stale(repair);
    var links =
        db.sql(
                """
                SELECT s.project_id,s.project_source_id,s.connector_revision,
                  EXISTS(SELECT 1 FROM approved_change a WHERE a.project_id=p.project_id AND a.end_confirmed_at IS NULL),
                  EXISTS(SELECT 1 FROM source_validation v WHERE v.project_source_id=s.project_source_id
                        AND v.analysis_id=? AND v.result_job_id=? AND v.candidate_revision=1
                        AND v.validation_status='PASSED' AND v.result_status='SUCCEEDED')
                FROM project_source s JOIN project p USING(project_id)
                WHERE s.source_id=? AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED')
                  AND (? OR s.project_source_id=?)
                ORDER BY s.project_source_id FOR SHARE OF s,p
                """)
            .params(repair.analysis(), repair.job(), source, repair.link() == null, repair.link())
            .query((r, n) ->
                new Link(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getInt(3),
                    r.getBoolean(4),
                    r.getBoolean(5)))
            .list();
    if (links.stream().anyMatch(Link::pending)) return null;
    if (links.isEmpty() || links.size() != repair.baselines().size()) return stale(repair);
    var baselines = new HashMap<UUID, JsonNode>();
    for (var item : repair.baselines())
      baselines.put(UUID.fromString(item.get("project_source_id").stringValue()), item);
    var navigation = repair.navigation();
    int revision = repair.revision();
    if (repair.link() == null) {
      navigation = repair.candidate().get("source_configs").get(0).get("navigation");
      revision = Math.incrementExact(revision);
    }
    var targets = new ArrayList<Mapping>();
    for (var row : links) {
      var base = baselines.get(row.link());
      if (!row.passed()
          || base == null
          || !row.project().toString().equals(base.get("project_id").stringValue())
          || row.revision()
              != base.get("connector_revision").intValue() + (repair.synced() ? 1 : 0))
        return stale(repair);
      targets.add(new Mapping(row.project(), row.link(), row.revision(), revision, navigation));
    }
    return new Plan(repair, targets, baselines);
  }

  private Plan stale(Repair repair) {
    db.sql("UPDATE source_repair SET status='STALE' WHERE analysis_job_id=?")
        .param(repair.job())
        .update();
    return null;
  }

  private boolean apply(UUID source, Plan plan, Map<UUID, Input> data) {
    var repair = plan.repair();
    var first = plan.targets().getFirst();
    if (repair.link() != null && !repair.synced()) {
      sync.request(
          repair.job(),
          source,
          first.project(),
          first.link(),
          data.get(first.link()).version(),
          first.revision());
      return true;
    }

    // 공유 규칙 변경과 해당 버전의 수집 등록은 함께 커밋한다.
    var job = collections.enqueue(source, plan.targets(), data, "RECOVERY", repair.analysis());
    if (job == null) return false;
    if (repair.link() == null) {
      int changed =
          db.sql(
                  """
                  UPDATE shared_source SET navigation_revision=?,list_navigation_rules=CAST(? AS jsonb)
                  WHERE source_id=? AND navigation_revision=? AND status='ACTIVE'
                  """)
              .params(
                  first.navigationRevision(), first.rules().toString(), source, repair.revision())
              .update();
      if (changed != 1) throw new IllegalStateException("Source revision changed during recovery");
    }
    db.sql(
            """
            UPDATE source_repair SET status='COLLECTING',recovery_job_id=? WHERE analysis_job_id=?
            """)
        .params(job, repair.job())
        .update();
    execution.attach(source, job);
    return true;
  }
}
