# Auth 개발 순서

[전체 흐름](../../docs/backend-architecture.md) · [계약](../../docs/contracts/openapi/auth.json) · [내부 호출](../../docs/contracts/openapi/internal.json) · [명세 18.3, 21.3, 22](../../docs/service-message-contracts.md) · [실행](README.md)

**현재** [가입 이메일 인증](src/main/java/com/weavo/auth/verification/api/VerificationController.java), [회원가입](src/main/java/com/weavo/auth/account/api/SignupController.java), [로그인](src/main/java/com/weavo/auth/session/api/SessionController.java), [공개키](src/main/java/com/weavo/auth/account/api/PublicKeysController.java)와 Control 전용 [계정 상태](src/main/java/com/weavo/auth/account/api/AccountStatusController.java)를 제공한다. [AuthSecurity](src/main/java/com/weavo/auth/AuthSecurity.java)에서 공개·사용자 인증·서비스 인증을 구분한다. [TokenIssuer](src/main/java/com/weavo/auth/session/infrastructure/TokenIssuer.java)는 서명키와 공개키의 일치를 확인하며 JWKS에는 공개키만 반환한다.

## 목표 클래스와 HTTP 진입점

```mermaid
classDiagram
    direction LR
    VerificationWindow : +allowsAttemptAt(now)
    VerificationService : +issue(email)
    VerificationService : +confirm(email, code)
    VerificationService : +consumeSignupProof(email, proof)
    VerificationService : +confirmReset(email, code)
    SessionService : +login(email, password)
    SessionService : +csrf(cookie)
    SessionService : +refresh(cookie, csrf)
    SessionService : +logout(cookie, csrf)
    WithdrawalService : +start(userId)
    VerificationStore --> VerificationWindow
    VerificationService --> VerificationStore
    VerificationService --> MailClient
    SignupController --> AccountService
    PasswordResetController --> AccountService
    AccountService --> RefreshSessionRepository
    VerificationService --> AccountRepository
    ProfileController --> AccountService
    AccountService --> NewPasswordPolicy
    AccountService --> VerificationService
    AccountService --> PasswordEncoder
    AccountService --> AccountRepository
    SessionController --> SessionService
    SessionService --> AccountRepository
    SessionService --> RefreshToken
    PublicKeysController --> TokenIssuer
    SessionService --> RefreshSessionRepository
    SessionService --> TokenIssuer
    WithdrawalService --> AccountStatusService
    WithdrawalService --> CleanupRepository
    WithdrawalService --> ControlCleanupClient
    AccountStatusController --> AccountStatusService
```

| 메서드와 경로 | 책임 위치 | 상태 | 입력 → 결과 |
|---|---|---|---|
| `POST /auth/v1/email-verifications` | `VerificationService.issue` | 연결 | email → 공급자 접수 후 202 |
| `POST /auth/v1/email-verifications/confirm` | `VerificationService.confirm` | 연결 | email·code → verification_token |
| `POST /auth/v1/signup` | `AccountService.signup` | 연결 | email·password·가입 증명 → 201 user_id |
| `POST /auth/v1/login` | `SessionService.login` | 연결 | 기존 계정 검증 → access token·refresh 쿠키·CSRF |
| `POST /auth/v1/refresh` | `SessionService.refresh` | 연결 | 쿠키·CSRF → 회전된 세션과 토큰 |
| `POST /auth/v1/logout` | `SessionService.logout` | 연결 | 쿠키·CSRF → 현재 세션 폐기 204 |
| `GET /auth/v1/me` | `AccountService.me` | 연결 | JWT → 내 정보 |
| `PATCH /auth/v1/me` | `AccountService.rename` | 연결 | JWT·이름 → 갱신된 내 정보 |
| `DELETE /auth/v1/me` | `WithdrawalService.start` | 연결 | JWT → Control 접수 확인 후 202 |
| `POST /auth/v1/password-reset-requests` | `VerificationService.sendReset` | 연결 | email → 계정 유무를 드러내지 않는 202 |
| `POST /auth/v1/password-reset-requests/confirm` | `VerificationService.confirmReset` | 연결 | email·code → reset_token |
| `POST /auth/v1/password-resets` | `AccountService.resetPassword` | 연결 | email·reset_token·new_password → 204 |
| `GET /auth/v1/csrf` | `SessionService.csrf` | 연결 | 허용 Origin·refresh 쿠키 → 세션 결합 csrf_token |
| `GET /auth/v1/jwks` | `PublicKeysController.keys` | 연결 | 키 설정 → 공개 JWKS |
| `POST /internal/v1/account-deletions/{job_id}/complete` | `WithdrawalService.complete` | 연결 | Control의 완료 통지 → 정리 후 재수신해도 204 |
| `GET /internal/v1/accounts/{user_id}/access-status` | `AccountStatusController.status` | 연결 | Control의 사용자 ID → access_status |

프로필 요청은 Auth의 공개키와 공통 `WebApiSecurity`의 검증 규칙을 사용한다. [ProfileController](src/main/java/com/weavo/auth/account/api/ProfileController.java)는 인증된 JWT의 사용자 ID를 사용하고, 이름은 공백을 정리한 뒤 검증한다. AccountRepository는 조회·수정 모두 사용자 ID와 ACTIVE 상태로 제한한다. 이름 변경은 한 번의 `UPDATE ... RETURNING`으로 변경 후 프로필을 반환한다.

[WithdrawalRecovery](src/main/java/com/weavo/auth/withdrawal/application/WithdrawalRecovery.java)는 30초마다 접수 결과가 없는 PENDING 요청을 최대 10건 조회한다. 조건부 갱신으로 재시도할 요청을 선점하고 트랜잭션 밖에서 Control을 호출한다. [V2](src/main/resources/db/migration/V2__account_cleanup_delivery.sql)의 시도 횟수로 최초 요청 거절과 재시도 중 거절을 구분한다. 완료 통지가 접수 기록보다 먼저 도착하면 503으로 재전송을 요청한다.

## 구현과 테스트 순서

1. **verification**에서 시작한다. api에서 이메일·6자리 문자열을 확인한다. Redis 값이 유실되거나 확인할 수 없으면 인증을 거절한다. application의 VerificationService가 가입과 초기화의 발송 결과를 구분한다. domain의 [VerificationWindow](src/main/java/com/weavo/auth/verification/domain/VerificationWindow.java)는 번호 발급 후 5분 미만·실패 횟수 5회 미만만 판정한다. [경계 테스트](src/test/java/com/weavo/auth/verification/domain/VerificationWindowTest.java)를 먼저 읽는다.
2. infrastructure의 VerificationStore는 Redis에서 목적·이메일·발급 건을 구분한다. 만료·실패 횟수 확인과 성공 시 번호 폐기·10분짜리 일회용 증명 발급을 원자적으로 처리한다. 재발송은 이전 번호와 증명을 무효화한다. MailClient의 늦은 실패는 해당 발급 건만 무효화한다. 초기화 메일의 개별 발송 실패는 계정 존재를 노출하지 않고 공통 장애는 503으로 구별한다.
3. **account**에서 신규 비밀번호가 10자 이상이고 영문·숫자·특수문자를 모두 포함하는지 확인한 뒤 용도와 이메일이 일치하는 증명만 한 번 소비한다. 가입은 계정 고유 제약을 확인한다. 초기화는 계정 잠금 아래 비밀번호 변경과 모든 refresh 세션 폐기를 한 번에 커밋한다. Redis 소비 후 DB 실패나 응답 유실은 재인증으로 복구한다. 기존 로그인에 신규 비밀번호 조건을 적용하지 않는다.
4. **session**의 [SessionService](src/main/java/com/weavo/auth/session/application/SessionService.java)는 로그인, CSRF 복원, refresh 회전과 로그아웃을 처리한다. CSRF 조회는 세션을 변경하지 않는다. 갱신은 CSRF 확인 후 계정 행을 잠그고 활성 상태를 확인한다. [RefreshSessionRepository](src/main/java/com/weavo/auth/session/infrastructure/RefreshSessionRepository.java)는 잠금 대기 후 다시 만료·폐기를 검사해 한 요청만 기존 세션을 폐기한다. 새 JWT 서명이나 세션 저장에 실패하면 폐기도 함께 롤백한다. DB에는 refresh 원문의 해시만 저장한다. 로그아웃은 해당 해시의 세션 행을 잠그고 CSRF를 검증한다. 이미 폐기된 세션의 정상 재요청은 폐기 시각을 바꾸지 않고 204로 응답한다.
5. **withdrawal**에서 [AccountStatusService.beginWithdrawal](src/main/java/com/weavo/auth/account/application/AccountStatusService.java)과 정리 요청 기록을 한 DB 트랜잭션으로 묶는다. Redis의 허용 상태를 먼저 차단하고 세션을 폐기한다. 커밋 후 Control로 정리를 요청한다. 응답 유실 시 차단을 유지한 채 같은 소유자로 재조회·재요청한다. 접수 전 확정 실패만 상태와 캐시를 복원한다. 접수와 정리 완료를 구분한다. 정리 실패 통지도 기록 후 204로 응답하되 성공으로 처리하지 않는다.

[Auth SQL](src/main/resources/db/migration/V1__accounts.sql)에서 AccountRepository는 `account`, RefreshSessionRepository는 `refresh_session`, CleanupRepository는 `account_cleanup`을 맡는다. 로그인·탈퇴 경합, 초기화 토큰의 가입 사용, 중복 확인, 새 번호 발송 후 이전 실패, Control 응답 유실·완료 재전달을 각각 검증한다. 로그에는 번호·토큰·쿠키·키 원문을 남기지 않는다.

## 비밀번호 초기화

VerificationService는 인증 목적별로 Redis 키와 해시 입력을 구분한다. 초기화 요청은 SMTP 결과를 기다리지 않고 접수한다. 발송은 프로세스 내 작업으로 처리하며 발급 건이 아직 유효할 때만 한 번 재시도한다. 발송에 실패한 건은 확인할 수 없으며 프로세스가 종료되면 미완료 건은 만료된다. 사용자는 새 번호를 요청할 수 있다.

번호를 증명으로 교체할 때 발급 당시 계정 ID를 유지한다. AccountService는 새 비밀번호를 검증하고 Redis에서 증명을 한 번 소비한다. 로그인·갱신과 같은 계정 행을 잠근 뒤 ID·이메일·활성 상태를 확인해 비밀번호를 변경하고 모든 refresh 세션을 폐기한다. DB가 롤백되어도 소비한 증명은 복구되지 않는다.

## 흐름 테스트

[담당 시나리오](src/test/resources/acceptance/auth.tsv)에서 하나를 골라 [테스트 실행과 연결 방법](../../docs/backend-flow-tests.md)을 따른다.
