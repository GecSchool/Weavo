package com.weavo.data.key.application;

import com.weavo.data.access.KeyUsage;
import com.weavo.data.access.ProjectKeys;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class KeyService {
  private static final Logger LOG = LoggerFactory.getLogger(KeyService.class);
  private static final int SECRET_BYTES = 32;

  private final SecureRandom random = new SecureRandom();
  private final ProjectKeys keys;
  private final KeyUsage usage;
  private final TransactionTemplate transactions;

  public KeyService(ProjectKeys keys, KeyUsage usage, TransactionTemplate transactions) {
    this.keys = keys;
    this.usage = usage;
    this.transactions = transactions;
  }

  public List<KeySummary> list(UUID projectId) {
    var active = keys.findActiveKeys(projectId);
    var lastUsed = usage.lastUsed(active.stream().map(ProjectKeys.ActiveKey::id).toList());
    return active.stream()
        .map(key -> new KeySummary(key.id(), key.name(), lastUsed.get(key.id())))
        .toList();
  }

  public IssuedKey issue(UUID projectId, String name) {
    var bytes = new byte[SECRET_BYTES];
    random.nextBytes(bytes);
    var issued =
        new IssuedKey(
            UUID.randomUUID(), Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    // 프로젝트 삭제와 겹쳐도 키가 남지 않도록 상태 확인과 저장을 같은 잠금 안에서 처리한다.
    transactions.executeWithoutResult(tx -> {
      if ("DELETED".equals(keys.lockProjectState(projectId))) throw new ProjectDeleted();
      keys.insert(projectId, issued.id(), name, issued.secret());
    });
    LOG.info("API key issued project_id={} key_id={}", projectId, issued.id());
    return issued;
  }

  /** 이미 폐기한 키는 다시 요청해도 성공한다. */
  public void revoke(UUID projectId, UUID keyId) {
    if (keys.revoke(projectId, keyId)) {
      LOG.info("API key revoked project_id={} key_id={}", projectId, keyId);
    } else if (!keys.exists(projectId, keyId)) {
      throw new KeyNotFound();
    }
  }

  public record KeySummary(UUID id, String name, Instant lastUsedAt) {}

  public record IssuedKey(UUID id, String secret) {
    @Override
    public String toString() {
      return "IssuedKey[id=" + id + ", secret=redacted]";
    }
  }

  public static final class ProjectDeleted extends RuntimeException {}

  public static final class KeyNotFound extends RuntimeException {}
}
