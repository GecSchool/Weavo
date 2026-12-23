# auth 서비스

[전체 흐름과 담당 서비스](../../docs/backend-architecture.md) → [이 서비스의 구현 순서·클래스·HTTP 목록](ARCHITECTURE.md)

Java 21과 Docker Compose의 로컬 PostgreSQL·Redis가 필요합니다. [로컬 실행 안내](../../docs/local-setup.md)에 따라 인프라를 시작하고 저장소 루트에서 `sh infra/local/prepare-test-databases.sh`를 한 번 실행합니다. 아래 명령은 이 서비스 디렉터리에서 실행합니다.

```bash
./gradlew bootRun
./gradlew test
./gradlew spotlessCheck
```

기본 포트는 8081이며 `GET /actuator/health`로 상태를 확인합니다. 로컬 설정은 `src/main/resources/application-local.properties`에 있습니다. 환경 변수 `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `SERVER_PORT`로 변경할 수 있습니다. 공개키 제공과 Control 전용 계정 상태 확인을 구현했습니다.

## 이메일 인증과 회원가입

로컬에서는 SMTP 수신기를 `127.0.0.1:1025`에 별도로 실행합니다. 기본 Compose에는 메일 수신기가 없습니다. 수신기가 없어도 Auth는 기동하지만 발송 요청은 503이 됩니다. 다른 SMTP 서버는 `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `WEAVO_MAIL_FROM`과 Spring Mail의 인증·TLS 설정을 사용합니다.

1. `POST /auth/v1/email-verifications`에 `email`을 보냅니다. SMTP 서버 접수 시 본문 없이 202를 반환합니다. 같은 주소에 대한 재발송 간격은 `WEAVO_VERIFICATION_RESEND_INTERVAL`로 설정합니다. 기본값은 30초이며 제한 중에는 429를 반환합니다.
2. `POST /auth/v1/email-verifications/confirm`에 같은 `email`과 6자리 문자열 `code`를 보냅니다. 5분 안에 최대 5회 확인할 수 있습니다. 성공하면 10분간 유효한 가입 전용 `verification_token`을 한 번 발급합니다. 재발송하면 이전 번호와 증명이 모두 무효화됩니다.
3. `POST /auth/v1/signup`에 `email`, `password`, `verification_token`을 보냅니다. 성공하면 201과 UUID 형식의 `user_id`를 반환합니다. 표시명은 이메일의 @ 앞부분이며 계정 상태는 ACTIVE입니다. 가입 후 로그인이 필요합니다.

신규 비밀번호는 영문자·숫자·ASCII 특수문자를 포함해 10자 이상이어야 합니다. 형식이 맞지 않으면 422 `INVALID_PASSWORD`를 반환하므로 같은 유효 증명으로 다시 제출할 수 있습니다. 다른 이메일의 증명, 만료되었거나 이미 사용한 증명은 거절합니다. 증명을 소비한 뒤 이메일이 중복되면 409를 반환합니다. 가입 결과가 불확실하면 로그인을 시도하거나 이메일을 다시 인증합니다.

번호와 증명은 Redis에 해시로 저장합니다. 로컬은 기동마다 임의의 키를 쓰므로 재시작하면 다시 인증해야 합니다. 여러 인스턴스에서 실행할 때는 동일한 비밀값을 `WEAVO_VERIFICATION_SECRET`으로 주입합니다. 키와 인증번호, 증명 원문을 로그에 남기지 않습니다.

가입 흐름 테스트는 로컬 PostgreSQL과 Redis를 사용하며 메일 발송만 대역으로 처리합니다. `./gradlew acceptanceTest -Pscenario=auth-signup`으로 가입과 증명 재사용 거절을 검증할 수 있습니다. 같은 방식으로 `auth-issue-code`, `auth-confirm`, `auth-password-invalid`를 선택합니다. 마지막 항목은 가입과 비밀번호 초기화에서 입력 오류를 고쳐 같은 증명으로 다시 제출하는 경우를 검증합니다.

## 로그인

`POST /auth/v1/login`에 `email`과 `password`를 보냅니다. 계정 행을 잠근 뒤 ACTIVE 상태와 현재 비밀번호를 확인하고 refresh 세션을 저장합니다. 기존 비밀번호에는 신규 비밀번호 정책을 적용하지 않습니다. 로그인에 성공하면 200과 `access_token`, `csrf_token`, HttpOnly·Secure `weavo_refresh` 쿠키를 반환합니다. 계정 없음·비활성·비밀번호 불일치는 모두 401입니다. 서명키가 없거나 세션을 저장할 수 없으면 503을 반환합니다.

- **로컬 실행** 시 별도의 키가 없다면 Auth를 실행할 PowerShell에서 `$env:WEAVO_EPHEMERAL_SIGNING_KEY="true"`를 설정하고 `.\gradlew.bat bootRun`을 실행합니다. local·test 프로필에서 두 키 설정이 모두 비어 있을 때만 임시 키를 생성합니다. 재시작하면 키가 바뀝니다.
- **공유 환경**에서는 `WEAVO_SIGNING_JWK`에 단일 RSA 서명용 개인 JWK를, `WEAVO_PUBLIC_JWKS`에 같은 kid와 공개 부분을 포함하는 JWKS를 설정합니다. 서명 알고리즘은 RS256입니다. 공개키만 있으면 JWKS 조회는 가능하지만 토큰을 발급하지 않습니다. 개인키는 비밀 설정으로 주입하며 저장소나 로그에 기록하지 않습니다.
- **수명**은 `WEAVO_ACCESS_TTL`(기본 10m), `WEAVO_REFRESH_TTL`(기본 14d, 초 단위)로 설정합니다. DB에는 refresh 값의 SHA-256 해시와 만료 시각만 저장합니다. CSRF 값은 해당 refresh 값에 결합됩니다.
- **브라우저**에서 쿠키의 경로는 `/auth/v1`이며 기본은 SameSite=Lax입니다. 웹과 API의 출처가 다르면 Auth의 `WEAVO_AUTH_ALLOWED_ORIGINS`에 허용할 정확한 Origin을 쉼표로 구분해 설정합니다. 목록에 일치하는 로그인·갱신 요청에는 자격 증명 CORS와 SameSite=None을 적용합니다. 로컬 Next.js 프록시에서 웹 Origin과 Auth가 보는 요청 호스트가 다르면 `http://localhost:3000`을 허용 목록에 추가합니다.

`./gradlew acceptanceTest -Pscenario=auth-login`은 가입부터 로그인, 공개키를 이용한 JWT 검증과 쿠키 발급까지 확인합니다.

## 로그인 복원과 갱신

1. 웹을 새로고침하면 쿠키를 포함해 `GET /auth/v1/csrf`를 호출합니다. 같은 출처 또는 허용 목록의 Origin을 확인합니다. 브라우저가 Origin을 생략하면 `Sec-Fetch-Site: same-origin`이 필요합니다. 유효한 세션이면 쿠키를 바꾸지 않고 `csrf_token`만 반환합니다.
2. `POST /auth/v1/refresh`에 같은 쿠키와 `X-CSRF-Token` 헤더를 전송합니다. 본문은 필요 없습니다. 성공 시 200과 새 `access_token`, `csrf_token`, `weavo_refresh` 쿠키를 반환합니다. 두 응답은 모두 캐시하지 않습니다.
3. 만료·폐기된 세션이나 비활성 계정에는 401을 반환합니다. CSRF 값이 없거나 다르면 403을 반환하고 세션을 유지합니다. 동시 갱신은 한 건만 성공합니다. 웹에서는 갱신 요청을 공유하고 회전 후 응답이 유실되면 다시 로그인합니다.

`./gradlew acceptanceTest -Pscenario=auth-refresh`로 회전과 이전 쿠키 거절을 확인합니다. `auth-csrf-read`는 CSRF 복원, `auth-csrf`는 헤더 누락 시 세션 유지를 확인합니다.

## 로그아웃

`POST /auth/v1/logout`에 `weavo_refresh` 쿠키와 해당 세션의 `X-CSRF-Token` 헤더를 보냅니다. 요청 본문은 필요 없습니다. 성공하면 현재 세션만 폐기하고 쿠키를 만료시킨 뒤 본문 없이 204를 반환합니다. 유효한 동일 요청을 다시 보내도 204입니다. 잘못된 CSRF 값은 403, 없거나 유효하지 않은 세션은 401로 거절합니다.

다른 로그인 세션은 유지됩니다. 웹은 로그아웃 성공 후 메모리의 access token과 CSRF 값을 지웁니다. 이미 발급된 access token은 만료 시각까지 유효합니다. `./gradlew acceptanceTest -Pscenario=auth-logout`으로 로그아웃과 이전 쿠키의 갱신 거절을 확인합니다.

## 내 정보 조회와 표시명 변경

두 요청 모두 로그인 시 받은 access JWT를 Authorization 헤더에 Bearer 방식으로 보냅니다. 현재 계정은 검증된 JWT의 `sub`로 결정합니다.

- `GET /auth/v1/me`는 본인의 `user_id`, `email`, `name`을 반환합니다.
- `PATCH /auth/v1/me`에 `{"name":"테스트"}`를 보내면 표시명만 바꾸고 기존 사용자 ID와 이메일, 새 이름을 반환합니다. 이름은 앞뒤 공백을 제거한 뒤 1~50자여야 합니다. 잘못된 이름은 422 `INVALID_NAME`으로 거절합니다.

인증이 없거나 토큰이 유효하지 않으면 401, 계정이 없거나 활성 상태가 아니면 403을 반환합니다. 공개키나 계정 정보를 확인할 수 없으면 503을 반환합니다.

`./gradlew acceptanceTest -Pscenario=auth-me`로 가입과 로그인 후 이름을 바꾸고 재조회하여 사용자 ID와 이메일이 유지되는지 확인합니다.

## 비밀번호 초기화

1. `POST /auth/v1/password-reset-requests`에 `email`을 보냅니다. 가입 여부와 개별 발송 결과에 관계없이 본문 없는 202로 접수를 알립니다. 메일은 활성 계정에만 백그라운드로 발송합니다. 재발송 제한 중에도 응답은 동일합니다. 메일 설정이나 저장소 등 공통 장애로 접수할 수 없으면 503을 반환합니다.
2. `POST /auth/v1/password-reset-requests/confirm`에 같은 `email`과 6자리 문자열 `code`를 보냅니다. 번호는 5분간 유효하고 5회 틀리면 폐기됩니다. 성공하면 10분간 유효한 일회용 `reset_token`을 반환합니다. 재발송하면 이전 초기화 번호와 증명은 무효가 됩니다. 가입 인증과는 별도로 관리합니다.
3. `POST /auth/v1/password-resets`에 `email`, `reset_token`, `new_password`를 보냅니다. 성공하면 본문 없이 204를 반환하고 해당 계정의 모든 refresh 세션을 폐기합니다. 기존 access token은 만료 시각까지 유효합니다. 새 비밀번호로 다시 로그인합니다.

422 `INVALID_PASSWORD`라면 비밀번호만 수정해 유효한 증명으로 재시도할 수 있습니다. 증명이 만료되거나 저장 오류·응답 유실로 변경 결과가 불분명하면 인증번호를 다시 요청합니다.

`./gradlew acceptanceTest -Pscenario=auth-reset`으로 비밀번호 변경과 세션 폐기를 검증합니다. `auth-reset-private`, `auth-wrong-purpose`, `auth-reset-db`로 계정 유무에 따른 응답, 다른 목적의 증명 거절, 저장 실패 시 롤백을 각각 확인할 수 있습니다.

## 회원 탈퇴와 정리 결과

`DELETE /auth/v1/me`는 access JWT로 본인을 확인합니다. Redis 접근 차단 후 계정 상태를 WITHDRAWING으로 변경하고 모든 refresh 세션을 폐기하며 정리 요청을 기록합니다. 커밋 후 Control의 접수가 확인되면 작업 ID와 함께 202를 반환합니다. 첫 요청에서 접수 거절이 확정되면 계정을 복구하고 409를 반환합니다. 폐기한 세션은 다시 사용할 수 없습니다.

접수 여부를 확인할 수 없으면 503을 반환하고 차단을 유지합니다. 같은 사용자의 재요청 또는 30초 주기의 자동 재확인으로 접수 결과를 복구합니다. 이미 접수된 요청은 기존 작업 ID를 반환합니다.

Control이 서비스 토큰으로 `POST /internal/v1/account-deletions/{job_id}/complete`를 호출하면 소유자와 작업 ID를 대조합니다. 성공 시 계정과 세션을 삭제하고 중복 통지에 응답할 수 있도록 정리 기록을 남깁니다. 실패 시 차단 상태에서 오류 코드를 보관합니다.

[인증 연결](../../docs/local-setup.md#인증-연결)과 [정리 요청 SQL](src/main/resources/db/migration/V2__account_cleanup_delivery.sql)을 참고합니다. `./gradlew acceptanceTest -Pscenario=auth-withdraw`와 `auth-callback`은 PostgreSQL과 Redis를 사용하며 Control 접수 응답은 대역으로 검증합니다.

## 코드 구조

기능별 패키지를 먼저 나누고 그 안에 필요한 책임을 둡니다. 아래 `account`에 공개키 조회, 계정 상태 확인 및 탈퇴 준비 코드가 있습니다. 실제 클래스와 하위 패키지는 구현에 맞춰 추가합니다.

```text
src/main/java/com/weavo/auth/
├── AuthApplication.java
└── account/
    ├── api/  # HTTP 요청·응답 및 DTO
    ├── application/  # 유스케이스 실행과 처리 순서 조정
    ├── domain/  # 업무 규칙과 도메인 모델
    └── infrastructure/  # DB·SQS·S3 등 외부 연동 구현
```

- 계층은 필요한 만큼만 사용합니다. DTO, Repository, 이벤트 리스너 등은 관련 기능과 책임에 맞춰 추가합니다.
- `infrastructure`에 외부 시스템 연결을 두고 애플리케이션 로직과 구분합니다. 공통 코드는 여러 기능에서 실제로 사용할 때 분리합니다.
- 테스트는 `src/test/java`에 해당 기능과 대응하는 패키지로 작성합니다. 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)를 참고하세요.

## 파일 배치 예시

아래는 **계정 관리 기능을 구현할 때의 가상 예시**입니다. 이 이름의 파일이나 실제 API·메시지 수신 기능이 이미 존재한다는 뜻은 아닙니다.

```text
account/
├── api/
│   ├── AccountController.java
│   └── AccountResponse.java
├── application/
│   └── AccountService.java
├── domain/
│   └── Account.java
└── infrastructure/
    └── AccountRepository.java
```

HTTP 요청 → `api`의 Controller → `application`의 Service → 필요한 도메인 규칙과 저장소 → 응답 DTO 순서로 이어질 수 있습니다. 구현이 단순하면 불필요한 클래스를 만들지 않습니다. 다른 기능은 같은 서비스 패키지 아래 별도의 기능 폴더로 추가할 수 있습니다.

테스트는 예를 들어 `src/test/java/com/weavo/auth/account/`에 대응시킵니다. Controller는 HTTP 경계, Service는 처리 결과, 저장소는 실제 쿼리·DB 동작을 검증하며 필요한 범위의 테스트를 선택합니다. 현재 존재하는 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)에 따로 정리되어 있습니다.

## DB 스키마 변경

이 서비스가 사용하는 DB의 테이블 구조는 `src/main/resources/db/migration/`의 Flyway SQL로 관리합니다. Spring 실행 시 적용되지 않은 SQL을 순서대로 실행합니다. 초기 테이블은 V1에 정의되어 있습니다.

다음 변경은 새 버전의 SQL로 작성합니다. 이미 공유 환경에 적용된 파일은 수정하지 않고 새 버전을 추가합니다.

`spring.jpa.hibernate.ddl-auto=none`으로 유지하며 테이블 자동 생성은 하지 않습니다. 로컬 PostgreSQL은 프로젝트 루트의 `docs/local-setup.md`를 참고하세요.
