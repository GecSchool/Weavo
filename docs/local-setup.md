# 로컬 개발 환경

## 준비

Git, Docker Desktop 및 Docker Compose가 필요합니다. Spring 서비스 개발에는 JDK 21, 프론트엔드에는 Node.js가 필요합니다. 분석·크롤러도 Java 21·Spring Boot를 사용합니다. 각 서비스의 버전과 실행 방법은 아래 표와 서비스 README를 참고하세요.

LocalStack 계정의 유효한 인증 토큰을 준비합니다. [Auth Tokens 페이지](https://app.localstack.cloud/workspace/auth-tokens)에 로그인해 개인 개발용 Developer Token을 확인합니다. Docker Compose로 실행할 때는 이 토큰이 필요합니다. 토큰은 다른 사람에게 전달하거나 Git에 커밋하지 않습니다.

## 실행

저장소 루트에서:

```bash
test -f infra/local/.env || cp infra/local/.env.example infra/local/.env
```

`infra/local/.env`의 `LOCALSTACK_AUTH_TOKEN`을 각자의 값으로 채웁니다. 이 파일은 Git에서 제외됩니다. 이후 Docker Desktop을 켜고 다음을 실행합니다.

```bash
docker compose --env-file infra/local/.env -f infra/local/compose.yaml up -d
docker compose --env-file infra/local/.env -f infra/local/compose.yaml ps
docker compose --env-file infra/local/.env -f infra/local/compose.yaml logs localstack
```

LocalStack READY 초기화가 완료되면 로그에 `Weavo local queues, DLQs and S3 bucket are ready.`가 표시됩니다. 서비스를 내릴 때는 다음을 사용합니다.

```bash
docker compose --env-file infra/local/.env -f infra/local/compose.yaml down
```

PostgreSQL 데이터는 Docker 볼륨에 남습니다. LocalStack의 상태는 기본적으로 종료 후 초기화되며 시작할 때 큐와 버킷이 다시 생성됩니다. `down -v`는 PostgreSQL 데이터도 삭제하므로 초기화가 필요할 때만 사용합니다.

## 로컬 자원

- PostgreSQL: `localhost:15432`, `weavo_auth`, `weavo_control`, `weavo_data` 데이터베이스. Data와 Ingestion이 `weavo_data`를 사용합니다.
- Redis: `localhost:16379`.
- LocalStack: `http://localhost:4566` (호스트에서 실행한 프로그램 기준), 리전 `ap-northeast-2`, 버킷 `weavo-local-artifacts`.
- SQS: `collection-schedule-requests`, `analysis-jobs`, `collection-priority-jobs`, `collection-scheduled-jobs`, `ingestion-jobs`, `control-results`. 각 큐에 대응하는 이름의 `-dlq` 큐도 생성합니다.

정기 수집 신호는 Control이 수신하고, 최초·수동·리비전·복구 작업은 우선 큐에서, 정기 작업은 정기 큐에서 Crawler가 수신합니다. Control 결과 큐는 결과를 유형별로 분기합니다. 양쪽 큐에 실행 가능한 작업이 있으면 각 Crawler 워커는 실제 실행 시작 기준으로 우선 3건 뒤에 정기 1건을 시작합니다. 로컬 고정 결과 모드는 각 서비스 README의 `worker-test` 실행 방법을 참고합니다.

DLQ는 만들어 두지만 기술 재전달 횟수와 redrive 정책은 아직 확정되지 않아 자동 연결하지 않습니다. EventBridge Scheduler도 Control이 공유 출처별 일정을 생성하는 흐름을 구현할 때 등록합니다. 정기 신호는 우선 큐로 직접 보내지 않습니다.

컨테이너에서 실행하는 서비스는 일반적으로 `localhost` 대신 같은 Compose 네트워크의 `postgres`, `redis`, `localstack`을 사용합니다. SQS 응답의 Queue URL도 소비자의 실행 위치에서 접근되는지 확인해야 합니다. 애플리케이션 서비스의 Docker 구성과 네트워크 연결은 해당 서비스 구현 시 추가합니다.

현재 리소스는 개발용이며 AWS 개발 환경의 리소스와 분리합니다. 파서 실행기를 구현한 뒤 로컬 Compose에서 격리 프로세스를 실행하고, Analysis·Crawler·Ingestion의 내부 실행기 주소와 서비스 자격 증명을 설정합니다. 코드 실행 환경에 서비스 자격 증명과 외부 네트워크 권한을 전달하지 않습니다. 실제 호출 형식과 기한은 메시지 명세 4.3 및 12.1을 따릅니다.

## 애플리케이션 실행

Node.js는 `apps/web/.nvmrc`의 22.23.3, Spring은 Java 21을 사용합니다. 각 서비스 디렉터리의 README에 설치·실행·테스트 명령이 있습니다. 프론트엔드는 `cd apps/web && nvm install && nvm use && npm ci && npm run dev`로 실행합니다.

로컬 인프라가 실행된 상태에서 Spring 서비스 디렉터리별로 `./gradlew bootRun`을 실행합니다. 상태 확인 주소는 각각 `http://localhost:8081/actuator/health` (Auth), 8082 (Control), 8083 (Data), 8084 (Ingestion)입니다. 포트와 DB 연결은 각 서비스의 `application-local.properties`에서 환경 변수로 변경할 수 있습니다.

Analysis·Crawler는 각 서비스 디렉터리에서 `WEAVO_ENV=local WEAVO_AWS_ENDPOINT_URL=http://localhost:4566 ./gradlew bootRun --args='--check'`로 큐·버킷 연결을 조회합니다. 메시지는 소비하지 않습니다. Chromium 설치와 브라우저 확인은 각 README의 `installChromium`·`browserSmokeTest`를 사용합니다. 배포 환경은 로컬 endpoint와 테스트 자격 증명을 사용하지 않으며 리소스 이름을 환경 변수로 지정합니다.

## 프로젝트 위치와 서비스별 안내

| 경로 | 구성 | 로컬 실행 |
|---|---|---|
| [웹](../apps/web/README.md) | Next.js · TypeScript · TanStack Query | `nvm use` 후 `npm ci && npm run dev` |
| [Auth](../services/auth/README.md) | Spring Boot · Java 21 | `./gradlew bootRun` (8081) |
| [Control](../services/control/README.md) | Spring Boot · Java 21 | `./gradlew bootRun` (8082) |
| [Data](../services/data/README.md) | Spring Boot · Java 21 | `./gradlew bootRun` (8083) |
| [Ingestion](../services/ingestion/README.md) | Spring Boot · Java 21 | `./gradlew bootRun` (8084) |
| [Analysis](../services/analysis/README.md) | Java 21 · Spring Boot · Playwright for Java | 서비스 README 참고 |
| [Crawler](../services/crawler/README.md) | Java 21 · Spring Boot · Playwright for Java | 서비스 README 참고 |

`infra/local/`에는 로컬 PostgreSQL·Redis·LocalStack 설정이 있고, `services/`와 `apps/`에는 각각 백엔드와 프론트엔드 프로젝트가 있습니다. 현재 `--check`는 연결 확인만 하며, 실제 업무 기능과 메시지 소비는 구현 전입니다.

## DB 스키마 변경 관리

PostgreSQL 인스턴스 하나에 `weavo_auth`, `weavo_control`, `weavo_data`가 각각 존재합니다. 각 DB의 스키마 변경은 Auth, Control, Ingestion의 `src/main/resources/db/migration/`에 버전별 Flyway SQL로 기록합니다. Data는 `weavo_data`를 Ingestion과 공유하며 마이그레이션을 실행하지 않습니다.

1. 테이블 설계를 정하고 소유 서비스에 `V1__create_...sql`처럼 버전과 설명을 붙인 SQL을 작성합니다.
2. 소유 서비스를 실행하면 아직 반영되지 않은 마이그레이션이 적용되고, Flyway 이력 테이블에 기록됩니다. `ddl-auto=none`을 유지해 JPA가 별도로 스키마를 변경하지 않게 합니다.
3. 변경 SQL과 애플리케이션 코드를 함께 리뷰·커밋하고, 다른 개발자도 같은 파일을 적용합니다. 이미 공유 환경에 적용된 파일은 수정하지 않고 새 버전을 추가합니다. 버전 번호 충돌은 병합 전에 조정합니다.
4. Data 개발 환경에서는 Ingestion이 `weavo_data` 마이그레이션을 적용한 뒤 Data를 실행합니다. 배포 시에도 DB 변경이 해당 버전의 Data보다 먼저 반영되도록 배포 순서를 정해야 합니다.

초기 테이블은 Auth·Control·Ingestion의 V1 SQL에 있습니다. 테스트 전 저장소 루트에서 `sh infra/local/prepare-test-databases.sh`를 실행하면 누락된 테스트 DB만 생성합니다. 기존 개발 DB에는 테스트 데이터를 쓰지 않습니다. 네 서비스의 Gradle 테스트는 test 프로필로 각각 `weavo_auth_test`, `weavo_control_test`, `weavo_data_test`(Ingestion·Data)를 사용합니다. 별도 DB를 사용할 때는 테스트 전용 `WEAVO_TEST_DATABASE_URL`을 지정합니다. 로컬 Data 테스트 전에 Ingestion 테스트를 실행해 마이그레이션을 적용합니다.

 DB 스키마 마이그레이션과 사용자 스키마 리비전에 따른 데이터 세트 교체는 별개의 작업입니다.

## 팀 내부 계약과 서비스 인증

- 팀 내부 OpenAPI·메시지 확인 방법은 [계약 문서 안내](contracts/README.md)를 따른다. 외부 사용자에게 OpenAPI를 배포하는 기능은 추가하지 않는다.
- 내부 HTTP는 사용자 JWT가 아닌 서비스별 전용 bearer 토큰으로 호출자와 경로 권한을 확인한다. 실토큰은 Git·로그에 기록하지 않는다. 실제 로컬 주입 변수와 서비스별 발급·회전, 운영 전송 보호는 인증 구현과 함께 구성하며 현재 환경에 이미 구현된 기능으로 간주하지 않는다.

### 백엔드 연결 확인

- Auth·Control·Data는 로컬 Redis 주소를 `REDIS_HOST`, `REDIS_PORT`로 설정합니다. Control·Ingestion의 local 프로필은 LocalStack 전용 SQS·S3 클라이언트를 생성합니다. 이 설정만으로 큐를 소비하지 않습니다.
#### 인증 연결

- Auth의 `WEAVO_PUBLIC_JWKS`에 서로 다른 kid를 가진 2048비트 이상 RSA **공개키**를 JWKS JSON으로 설정합니다. 개인키가 섞인 공개키 설정은 거부합니다. 로그인에는 같은 kid의 서명용 개인 JWK를 `WEAVO_SIGNING_JWK`로 별도 주입합니다.
- 키를 설정하지 않은 로컬 환경에서 로그인까지 확인하려면 Auth 실행 전에 `WEAVO_EPHEMERAL_SIGNING_KEY=true`를 설정합니다. 임시 키는 재시작하면 바뀝니다. 키와 임시 키 설정이 모두 없으면 공개키 조회와 토큰 발급은 503입니다. [Auth 로그인 설정](../services/auth/README.md#로그인)을 참고하세요.
- Control과 Data는 `WEAVO_AUTH_ORIGIN`(기본 http://localhost:8081)의 공개키를 캐시합니다. JWT의 RS256 서명, exp, UUID sub, `WEAVO_JWT_ISSUER`(기본 weavo-auth), `WEAVO_JWT_AUDIENCE`(기본 weavo-api)를 검증합니다.
- 서비스마다 별도 내부 토큰을 주입합니다. 아래 표에서 같은 행의 두 변수는 값이 같아야 합니다. 브라우저에는 전달하지 않습니다.

| 호출 | 호출 측 설정 | 수신 측 설정 |
|---|---|---|
| Data → Control 프로젝트 권한 | Data의 `WEAVO_SERVICE_TOKEN` | Control의 `WEAVO_DATA_SERVICE_TOKEN` |
| Control → Auth 계정 원본·정리 완료 통지 | Control의 `WEAVO_SERVICE_TOKEN` | Auth의 `WEAVO_CONTROL_SERVICE_TOKEN` |
| Control → Ingestion 내부 조회 | Control의 `WEAVO_SERVICE_TOKEN` | Ingestion의 `WEAVO_CONTROL_SERVICE_TOKEN` |

- Auth → Control 탈퇴 접수에는 Auth의 `WEAVO_CONTROL_ORIGIN`(기본 http://localhost:8082)과 `WEAVO_SERVICE_TOKEN`을 사용합니다. 발신 토큰을 설정하지 않으면 계정을 변경하기 전에 503을 반환합니다. Control의 정리 접수 API는 구현 예정이므로 Auth 테스트에서는 대역을 사용합니다.

- Data의 `WEAVO_CONTROL_ORIGIN` 기본값은 http://localhost:8082입니다. 사용자 요청은 JWT를, 외부 레코드 조회는 X-API-Key를 사용합니다. Data는 Control에 검증된 주체 유형과 ID, 범위만 전달합니다.
- Auth가 기록한 Redis 계정 상태의 유효기간은 60초입니다. Control은 누락·불명·장애 때만 Auth를 호출합니다. Auth와 Control은 같은 Redis 기본 노드를 사용합니다. 상태 캐시는 백업에서 복원하지 않습니다. Redis 연결·명령 제한은 각각 `WEAVO_REDIS_CONNECT_TIMEOUT`(500ms), `WEAVO_REDIS_TIMEOUT`(750ms)입니다.
- 테스트용 PostgreSQL 준비 후 저장소 루트에서 아래 명령을 실행합니다. 실제 Redis 검증은 `WEAVO_TEST_REDIS_PORT`가 있을 때 실행합니다. 테스트가 생성한 무작위 키만 정리합니다.

```sh
export WEAVO_TEST_REDIS_PORT=16379
for service in shared/http-api auth control ingestion data; do
  services/control/gradlew -p "services/$service" spotlessCheck test --rerun-tasks || break
done
```
