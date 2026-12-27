package com.weavo.control.collection.application;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class IssueNotifications {
  private static final Logger LOG = LoggerFactory.getLogger(IssueNotifications.class);

  public record Notice(
      UUID issueId, UUID ownerId, UUID projectId, UUID projectSourceId, String code) {}

  @FunctionalInterface
  public interface Sender {
    /** 공급자가 멱등 키를 지원하면 issueId를 사용한다. 접수 실패 시 예외를 던진다. */
    void send(Notice notice);
  }

  private record Claim(Notice notice, int attempt) {}

  private final JdbcClient db;
  private final TransactionTemplate transactions;
  private final Sender sender;
  private final int maxAttempts;

  @Autowired
  IssueNotifications(
      JdbcClient db,
      TransactionTemplate transactions,
      @Value("${weavo.notifications.max-attempts:3}") int maxAttempts,
      ObjectProvider<Sender> senders) {
    this(db, transactions, senders.getIfAvailable(), maxAttempts);
  }

  public IssueNotifications(
      JdbcClient db, TransactionTemplate transactions, Sender sender, int maxAttempts) {
    if (maxAttempts < 1)
      throw new IllegalArgumentException("Notification attempts must be positive");
    this.db = db;
    this.transactions = transactions;
    this.sender = sender;
    this.maxAttempts = maxAttempts;
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public boolean sendNext() {
    if (sender == null) return false;
    var claim = transactions.execute(tx -> claim());
    if (claim == null) return false;
    var issue = claim.notice().issueId();
    try {
      sender.send(claim.notice());
    } catch (RuntimeException failure) {
      db.sql(
              """
              UPDATE issue_notification
              SET next_attempt_at=clock_timestamp()+
                least(300,power(2,least(attempts,9))) * (0.5+random()/2) * interval '1 second'
              WHERE issue_id=? AND attempts=? AND delivered_at IS NULL
              """)
          .params(issue, claim.attempt())
          .update();
      LOG.warn("Issue notification failed for {} ({})", issue, failure.getClass().getSimpleName());
      return true;
    }
    // 임대가 만료되어 다음 발송이 시작됐다면 이전 응답으로 덮어쓰지 않는다.
    db.sql(
            """
            UPDATE issue_notification SET delivered_at=clock_timestamp()
            WHERE issue_id=? AND attempts=? AND delivered_at IS NULL
            """)
        .params(issue, claim.attempt())
        .update();
    return true;
  }

  private Claim claim() {
    return db.sql(
            """
            WITH due AS (
              SELECT n.issue_id,p.owner_id,i.project_id,i.project_source_id,i.code
              FROM issue_notification n JOIN source_issue i USING(issue_id)
              JOIN project p ON p.project_id=i.project_id
              JOIN project_source s ON s.project_id=i.project_id AND s.project_source_id=i.project_source_id
              WHERE n.delivered_at IS NULL AND n.attempts<? AND n.next_attempt_at<=clock_timestamp()
                AND i.resolved_at IS NULL AND p.email_enabled AND p.status NOT IN ('DELETING','DELETE_FAILED')
              ORDER BY n.next_attempt_at,n.issue_id LIMIT 1 FOR UPDATE OF n SKIP LOCKED
            )
            UPDATE issue_notification n SET attempts=n.attempts+1,
              next_attempt_at=clock_timestamp()+interval '60 seconds'
            FROM due WHERE n.issue_id=due.issue_id
            RETURNING n.issue_id,due.owner_id,due.project_id,due.project_source_id,due.code,n.attempts
            """)
        .param(maxAttempts)
        .query((r, n) ->
            new Claim(
                new Notice(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getObject(4, UUID.class),
                    r.getString(5)),
                r.getInt(6)))
        .optional()
        .orElse(null);
  }
}
