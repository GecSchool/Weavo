package com.weavo.auth.verification.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;

@Service
public class VerificationService {
  private final VerificationStore store;
  private final MailClient mail;
  private final SecureRandom random = new SecureRandom();
  private final SecretKeySpec secret;

  public VerificationService(
      VerificationStore store,
      MailClient mail,
      @Value("${weavo.verification.secret}") String secret) {
    this.store = store;
    this.mail = mail;
    this.secret = new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256");
  }

  public void issue(String email) {
    String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
    String attempt = UUID.randomUUID().toString();
    if (!store.issue(email, attempt, hash("code", email, code))) {
      throw new TooManyRequests();
    }
    try {
      mail.sendSignupCode(email, code);
    } catch (MailException ex) {
      store.finishDelivery(email, attempt, false);
      throw ex;
    }
    if (!store.finishDelivery(email, attempt, true)) {
      throw new Superseded();
    }
  }

  public String confirm(String email, String code) {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String proof = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    if (!store.confirm(email, hash("code", email, code), hash("proof", email, proof))) {
      throw new InvalidCode();
    }
    return proof;
  }

  /** 회원가입에서 입력을 검증한 뒤 계정을 생성하기 직전에 한 번 소비한다. */
  public boolean consumeSignupProof(String email, String proof) {
    return proof != null && !proof.isBlank() && store.consume(email, hash("proof", email, proof));
  }

  private String hash(String kind, String email, String value) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(secret);
      mac.update(("signup:" + kind + ":" + email + ":").getBytes(UTF_8));
      return HexFormat.of().formatHex(mac.doFinal(value.getBytes(UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public static final class InvalidCode extends RuntimeException {}

  public static final class TooManyRequests extends RuntimeException {}

  public static final class Superseded extends RuntimeException {}
}
