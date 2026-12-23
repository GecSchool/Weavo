package com.weavo.auth.account.application;

import com.weavo.auth.account.domain.AccountProfile;
import com.weavo.auth.account.domain.NewPasswordPolicy;
import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.verification.application.VerificationService;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AccountService {
  private final VerificationService verification;
  private final PasswordEncoder passwords;
  private final AccountRepository accounts;

  public AccountService(
      VerificationService verification, PasswordEncoder passwords, AccountRepository accounts) {
    this.verification = verification;
    this.passwords = passwords;
    this.accounts = accounts;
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
