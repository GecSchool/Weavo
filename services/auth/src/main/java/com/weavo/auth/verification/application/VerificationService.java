package com.weavo.auth.verification.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;

@Service
public class VerificationService {
  private static final Logger log = LoggerFactory.getLogger(VerificationService.class);
  private final VerificationStore store;
  private final MailClient mail;
  private final AccountRepository accounts;
  private final Executor deliveries;
  private final SecureRandom random = new SecureRandom();
  private final SecretKeySpec secret;

  public VerificationService(
      VerificationStore store,
      MailClient mail,
      AccountRepository accounts,
      @Qualifier("applicationTaskExecutor") Executor deliveries,
      @Value("${weavo.verification.secret}") String secret) {
    this.store = store;
    this.mail = mail;
    this.accounts = accounts;
    this.deliveries = deliveries;
    this.secret = new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256");
  }

  public void issue(String email) {
    String key = VerificationStore.signupKey(email);
    String code = newCode();
    String attempt = UUID.randomUUID().toString();
    if (!store.issue(key, attempt, hash("signup:code", email, code))) {
      throw new TooManyRequests();
    }
    try {
      mail.sendSignupCode(email, code);
    } catch (MailException ex) {
      store.finishDelivery(key, attempt, false);
      throw ex;
    }
    if (!store.finishDelivery(key, attempt, true)) {
      throw new Superseded();
    }
  }

  public void sendReset(String email) {
    // 공통 장애는 계정 유무를 확인하기 전에 처리한다.
    mail.checkConfiguration();
    var owner = accounts.activeIdByEmail(email);
    String key = VerificationStore.resetKey(email);
    String code = newCode();
    String attempt = UUID.randomUUID().toString();
    if (!store.issue(
        key, attempt, hash("reset:code", email, code), owner.map(UUID::toString).orElse(""))) {
      return;
    }
    // 모든 주소에 같은 작업을 접수한다. HTTP 응답은 메일 공급자의 응답을 기다리지 않는다.
    try {
      deliveries.execute(() -> {
        try {
          boolean sent = owner.isPresent() && deliverReset(email, code, key, attempt);
          store.finishDelivery(key, attempt, sent);
        } catch (DataAccessException failure) {
          // 접수 후 저장소 장애가 발생하면 미확인 번호는 pending 상태로 만료된다.
          log.warn("비밀번호 초기화 메일의 발송 상태를 확인할 수 없습니다.");
        }
      });
    } catch (RejectedExecutionException unavailable) {
      store.finishDelivery(key, attempt, false);
      throw unavailable;
    }
  }

  private boolean deliverReset(String email, String code, String key, String attempt) {
    for (int i = 0; i < 2; i++) {
      if (!store.pending(key, attempt)) return false;
      try {
        mail.sendResetCode(email, code);
        return true;
      } catch (MailException failure) {
        // 공급자 예외에는 수신자와 본문이 포함될 수 있다.
        log.warn("비밀번호 초기화 메일 발송 실패 (시도 {})", i + 1);
      }
    }
    return false;
  }

  private String newCode() {
    return String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
  }

  public String confirm(String email, String code) {
    return confirm(VerificationStore.signupKey(email), "signup", email, code);
  }

  public String confirmReset(String email, String code) {
    return confirm(VerificationStore.resetKey(email), "reset", email, code);
  }

  private String confirm(String key, String purpose, String email, String code) {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String proof = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    if (!store.confirm(
        key, hash(purpose + ":code", email, code), hash(purpose + ":proof", email, proof))) {
      throw new InvalidCode();
    }
    return proof;
  }

  /** 회원가입에서 입력을 검증한 뒤 계정을 생성하기 직전에 한 번 소비한다. */
  public boolean consumeSignupProof(String email, String proof) {
    return proof != null
        && !proof.isBlank()
        && store
            .consume(VerificationStore.signupKey(email), hash("signup:proof", email, proof))
            .isPresent();
  }

  public Optional<UUID> consumeResetProof(String email, String proof) {
    if (proof == null || proof.isBlank()) return Optional.empty();
    return store
        .consume(VerificationStore.resetKey(email), hash("reset:proof", email, proof))
        .filter(owner -> !owner.isBlank())
        .map(UUID::fromString);
  }

  private String hash(String kind, String email, String value) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(secret);
      mac.update((kind + ":" + email + ":").getBytes(UTF_8));
      return HexFormat.of().formatHex(mac.doFinal(value.getBytes(UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public static final class InvalidCode extends RuntimeException {}

  public static final class TooManyRequests extends RuntimeException {}

  public static final class Superseded extends RuntimeException {}
}
