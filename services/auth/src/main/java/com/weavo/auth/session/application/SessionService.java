package com.weavo.auth.session.application;

import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.account.infrastructure.AccountRepository.LoginAccount;
import com.weavo.auth.session.domain.RefreshToken;
import com.weavo.auth.session.infrastructure.RefreshSessionRepository;
import com.weavo.auth.session.infrastructure.TokenIssuer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionService {
  private final AccountRepository accounts;
  private final PasswordEncoder passwords;
  private final RefreshSessionRepository sessions;
  private final TokenIssuer tokens;
  private final Duration refreshTtl;
  private final String missingAccountHash;

  public SessionService(
      AccountRepository accounts,
      PasswordEncoder passwords,
      RefreshSessionRepository sessions,
      TokenIssuer tokens,
      @Value("${weavo.auth.refresh-ttl}") Duration refreshTtl) {
    if (refreshTtl.toSeconds() < 1 || refreshTtl.getNano() != 0) {
      throw new IllegalArgumentException("Refresh lifetime must be a positive number of seconds");
    }
    this.accounts = accounts;
    this.passwords = passwords;
    this.sessions = sessions;
    this.tokens = tokens;
    this.refreshTtl = refreshTtl;
    this.missingAccountHash = passwords.encode(UUID.randomUUID().toString());
  }

  @Transactional
  public Login login(String email, String password) {
    // 비밀번호 초기화와 탈퇴도 같은 행을 잠근다. 잠금 후 읽은 상태로만 발급한다.
    var account = accounts.lockByEmail(email).filter(row -> "ACTIVE".equals(row.status()));
    boolean matches =
        passwords.matches(
            password, account.map(LoginAccount::passwordHash).orElse(missingAccountHash));
    if (!matches || account.isEmpty()) {
      throw new InvalidCredentials();
    }

    return issue(account.get().userId());
  }

  @Transactional(readOnly = true)
  public String csrf(String cookie) {
    var current = RefreshToken.fromCookie(cookie).orElseThrow(InvalidSession::new);
    sessions.activeOwner(current.hash()).orElseThrow(InvalidSession::new);
    return current.csrf();
  }

  @Transactional
  public Login refresh(String cookie, String csrf) {
    var current = RefreshToken.fromCookie(cookie).orElseThrow(InvalidSession::new);
    var hash = current.hash();
    var userId = sessions.activeOwner(hash).orElseThrow(InvalidSession::new);
    if (!current.matchesCsrf(csrf)) throw new InvalidCsrf();

    // 탈퇴·초기화와 같은 순서로 계정을 잠근 뒤 세션을 다시 확인하면서 폐기한다.
    if (!accounts.lockActive(userId) || !sessions.revokeActive(userId, hash)) {
      throw new InvalidSession();
    }
    return issue(userId);
  }

  @Transactional
  public void logout(String cookie, String csrf) {
    var current = RefreshToken.fromCookie(cookie).orElseThrow(InvalidSession::new);
    var hash = current.hash();
    var session = sessions.lockForLogout(hash).orElseThrow(InvalidSession::new);
    if (!current.matchesCsrf(csrf)) throw new InvalidCsrf();
    if (!session.revoked() && !sessions.revokeActive(session.userId(), hash)) {
      throw new InvalidSession();
    }
  }

  private Login issue(UUID userId) {
    var now = Instant.now();
    var refresh = new RefreshToken();
    var access = tokens.issue(userId, now);
    sessions.insert(userId, refresh.hash(), now.plus(refreshTtl));
    return new Login(access, refresh.csrf(), refresh.cookieValue(), refreshTtl);
  }

  public record Login(
      String accessToken, String csrfToken, String refreshCookie, Duration lifetime) {
    @Override
    public String toString() {
      return "Login[redacted]";
    }
  }

  public static final class InvalidCredentials extends RuntimeException {}

  public static final class InvalidSession extends RuntimeException {}

  public static final class InvalidCsrf extends RuntimeException {}
}
