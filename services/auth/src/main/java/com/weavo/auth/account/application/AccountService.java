package com.weavo.auth.account.application;

import com.weavo.auth.account.domain.AccountProfile;
import com.weavo.auth.account.domain.NewPasswordPolicy;
import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.session.infrastructure.RefreshSessionRepository;
import com.weavo.auth.verification.application.VerificationService;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
  private final VerificationService verification;
  private final PasswordEncoder passwords;
  private final AccountRepository accounts;
  private final RefreshSessionRepository sessions;

  public AccountService(
      VerificationService verification,
      PasswordEncoder passwords,
      AccountRepository accounts,
      RefreshSessionRepository sessions) {
    this.verification = verification;
    this.passwords = passwords;
    this.accounts = accounts;
    this.sessions = sessions;
  }

  public UUID signup(String email, String password, String verificationToken) {
    if (!NewPasswordPolicy.accepts(password)) {
      throw new InvalidPassword();
    }
    if (!verification.consumeSignupProof(email, verificationToken)) {
      throw new InvalidProof();
    }

    // 증명은 한 번만 사용한다. DB 오류나 중복 가입이 발생해도 복원하지 않는다.
    UUID id = UUID.randomUUID();
    String displayName = email.substring(0, email.lastIndexOf('@'));
    if (!accounts.insertActive(id, email, passwords.encode(password), displayName)) {
      throw new DuplicateEmail();
    }
    return id;
  }

  @Transactional
  public void resetPassword(String email, String proof, String newPassword) {
    if (!NewPasswordPolicy.accepts(newPassword)) throw new InvalidPassword();
    // Redis에서 소비한 증명은 아래 DB 트랜잭션이 롤백되어도 복원하지 않는다.
    UUID owner = verification.consumeResetProof(email, proof).orElseThrow(InvalidProof::new);
    String encoded = passwords.encode(newPassword);
    // 로그인·갱신과 같은 계정 행을 먼저 잠가 비밀번호 변경과 세션 폐기를 직렬화한다.
    if (!accounts.lockActive(owner) || !accounts.changePassword(owner, email, encoded)) {
      throw new InvalidProof();
    }
    sessions.revokeAll(owner);
  }

  public AccountProfile me(UUID userId) {
    return accounts.findActiveProfile(userId).orElseThrow(AccountForbidden::new);
  }

  public AccountProfile rename(UUID userId, String name) {
    return accounts.renameActive(userId, name).orElseThrow(AccountForbidden::new);
  }

  public static final class AccountForbidden extends RuntimeException {}

  public static final class InvalidPassword extends RuntimeException {}

  public static final class InvalidProof extends RuntimeException {}

  public static final class DuplicateEmail extends RuntimeException {}
}
