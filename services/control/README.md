# control 서비스

[전체 흐름과 담당 서비스](../../docs/backend-architecture.md) → [이 서비스의 구현 순서·클래스·HTTP 목록](ARCHITECTURE.md)

Java 21과 Docker Compose의 로컬 PostgreSQL이 필요합니다. [로컬 실행 안내](../../docs/local-setup.md)에 따라 인프라를 시작하고 저장소 루트에서 `sh infra/local/prepare-test-databases.sh`를 한 번 실행합니다. 아래 명령은 이 서비스 디렉터리에서 실행합니다.

```bash
./gradlew bootRun
./gradlew test
./gradlew spotlessCheck
```

기본 포트는 8082이며 `GET /actuator/health`로 상태를 확인합니다. 로컬 설정은 `src/main/resources/application-local.properties`에 있습니다. 환경 변수 `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `SERVER_PORT`로 변경할 수 있습니다. 웹 JWT 검증에 Auth 공개키를 사용합니다. [계정 상태 확인](src/main/java/com/weavo/control/access/AccountAccess.java)은 Redis 상태가 없거나 불명확하거나 조회에 실패할 때만 Auth에 원본을 요청합니다. [프로젝트 권한 확인](src/main/java/com/weavo/control/project/application/ProjectAccess.java)은 Data 요청의 소유권·상태·범위를 검사한 뒤 같은 계정 상태 검사를 적용합니다. 서비스 토큰 설정은 [인증 연결](../../docs/local-setup.md#인증-연결)을 참고합니다.

## 첫 작업과 검증

[프로젝트 조회 통합 테스트](src/test/java/com/weavo/control/project/ProjectLookupTest.java)를 실행하면 테스트에서만 RSA 키와 Auth 대역을 생성합니다. 실제 로그인 서버 없이 서명 검증, 내부 계정 확인, 소유자 범위 조회와 응답을 확인할 수 있습니다.

```bash
./gradlew test --tests '*ProjectLookupTest'
```

1. [컨트롤러](src/main/java/com/weavo/control/project/api/ProjectController.java)에서 UUID 형식, 인증 주체, 오류 응답을 확인합니다.
2. [서비스](src/main/java/com/weavo/control/project/application/ProjectService.java)는 같은 읽기 트랜잭션에서 소유자와 삭제 상태를 검사하고 출처별 결과를 읽습니다.
3. [저장소](src/main/java/com/weavo/control/project/infrastructure/ProjectRepository.java)와 [출처 조회](src/main/java/com/weavo/control/project/infrastructure/ProjectSourceQuery.java)를 따라가며 프로젝트 소유권, 같은 수집 회차의 적재 결과, 미측정과 실제 0건을 구분합니다.
4. [테스트 패키지](src/test/java/com/weavo/control/project/)에서 서비스 단위, 웹 슬라이스, PostgreSQL JPA 슬라이스와 통합 테스트를 비교합니다. [테스트 데이터](src/test/resources/project.sql)는 테스트 트랜잭션에서 롤백합니다.

작업 원장 작성 시 실제 수집은 `COLLECTION`, 그 하위 적재는 `INGESTION`으로 기록합니다. 재확인 대표 `ANALYSIS` 작업은 `RECHECK_SOURCE` 분석을 연결하고 후속 수집·적재가 끝나면 완료 시각을 남깁니다. 이 값들은 조회 예제에서 사용한 내부 DB 표기입니다. 실제 작업 생성 및 연동은 #15에서 함께 검증합니다.

## 코드 구조

기능별 패키지를 먼저 나누고 그 안에 필요한 책임을 둡니다. 아래 `project`에는 프로젝트 상세 조회가 있고, `collection`에는 최신값 응답의 대상 대조 규칙이 있습니다. 실제 클래스와 하위 패키지는 구현에 맞춰 추가합니다.

```text
src/main/java/com/weavo/control/
├── ControlApplication.java
└── project/
    ├── api/  # HTTP 요청·응답 및 DTO
    ├── application/  # 유스케이스 실행과 처리 순서 조정
    ├── domain/  # 업무 규칙과 도메인 모델
    └── infrastructure/  # DB·SQS·S3 등 외부 연동 구현
```

- 계층은 필요한 만큼만 사용합니다. DTO, Repository, 이벤트 리스너 등은 관련 기능과 책임에 맞춰 추가합니다.
- `infrastructure`에 외부 시스템 연결을 두고 애플리케이션 로직과 구분합니다. 공통 코드는 여러 기능에서 실제로 사용할 때 분리합니다.
- 테스트는 `src/test/java`에 해당 기능과 대응하는 패키지로 작성합니다. 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)를 참고하세요.

## 파일 배치 예시

프로젝트 조회의 주요 클래스는 다음과 같습니다.

```text
project/
├── api/
│   ├── ProjectController.java
│   └── ProjectResponse.java
├── application/
│   └── ProjectService.java
├── domain/
│   └── Project.java
└── infrastructure/
    ├── ProjectRepository.java
    └── ProjectSourceQuery.java
```

HTTP 요청 → `api`의 Controller → `application`의 Service → 필요한 도메인 규칙과 저장소 → 응답 DTO 순서로 이어질 수 있습니다. 구현이 단순하면 불필요한 클래스를 만들지 않습니다. 다른 기능은 같은 서비스 패키지 아래 별도의 기능 폴더로 추가할 수 있습니다.

테스트는 예를 들어 `src/test/java/com/weavo/control/project/`에 대응시킵니다. Controller는 HTTP 경계, Service는 처리 결과, 저장소는 실제 쿼리·DB 동작을 검증하며 필요한 범위의 테스트를 선택합니다. 현재 존재하는 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)에 따로 정리되어 있습니다.

## DB 스키마 변경

이 서비스가 사용하는 DB의 테이블 구조는 `src/main/resources/db/migration/`의 Flyway SQL로 관리합니다. Spring 실행 시 적용되지 않은 SQL을 순서대로 실행합니다. 초기 테이블은 V1에 정의되어 있습니다.

다음 변경은 새 버전의 SQL로 작성합니다. 이미 공유 환경에 적용된 파일은 수정하지 않고 새 버전을 추가합니다.

`spring.jpa.hibernate.ddl-auto=none`으로 유지하며 테이블 자동 생성은 하지 않습니다. 로컬 PostgreSQL은 프로젝트 루트의 `docs/local-setup.md`를 참고하세요.

## 워커 작업 원장

생산 유스케이스에서 `JobLedger.enqueue`를 호출하면 호출자의 트랜잭션에서 작업과 원본 명령을 함께 저장합니다. 커밋 후 Control이 분석·우선 수집·정기 수집 큐로 발행합니다. 실패하거나 선점되지 않은 작업은 같은 명령으로 재발행합니다. 활성 시도는 실행 종료 기한까지 갱신할 수 있습니다. 시작 기한이 지났고 유효한 시도가 없으면 실패로 종료합니다.

Control의 `WEAVO_ANALYSIS_SERVICE_TOKEN`과 `WEAVO_CRAWLER_SERVICE_TOKEN`은 각각 해당 워커의 `WEAVO_SERVICE_TOKEN`과 맞춥니다. 두 서비스는 서로 다른 값을 사용합니다. 임대 길이(`weavo.jobs.lease-seconds`, 기본 30초)는 워커 heartbeat 간격보다 길게 설정합니다. 미선점 명령의 재발행 간격은 `weavo.jobs.redelivery-seconds`(기본 60초)입니다.

## 최초 분석 요청

소유 프로젝트의 `POST /control/v1/projects/{p}/analyses`에 `mode=initial`과 출처 연결 ID 목록을 보냅니다. 응답은 202와 `analysis_id`, `job_id`입니다. 순서가 달라도 같은 출처 집합의 진행 중 요청은 같은 ID로 응답합니다. 집합이 다르면 409의 `error.details`에 현재 두 ID를 반환합니다. 시작 대기 기한은 `weavo.analysis.start-window-seconds`(기본 600초), 최초 분석 실행 예산은 300초입니다.

## 최초 분석 결과 조회

Control은 `control-results`의 `analysis.completed` 중 `INITIAL`, `RETRY_SOURCE`, `REVALIDATE` 결과를 처리합니다. 현재 작업·시도·리비전과 S3 샘플을 확인한 뒤 후보와 출처별 결과를 함께 기록합니다. 동일 이벤트를 다시 받아도 결과는 한 번만 반영됩니다. 분석 처리기가 맡지 않은 결과는 같은 리스너에서 최초 변경 처리기로 전달하며, 어느 쪽도 처리하지 않은 메시지는 삭제하지 않습니다.

프로젝트 소유자는 `GET /control/v1/projects/{projectId}/analyses/{analysisId}`로 진행 상태, 후보 필드, 출처 규칙과 검증 샘플을 조회합니다. 테스트에서 큐 폴링을 끄려면 `weavo.analysis.results-enabled=false`를 사용합니다.

최초 분석 후보에서 실패 출처는 `POST .../analyses/{a}/sources/{s}/retry`로 재시도합니다. 같은 출처와 revision의 진행 중 요청은 같은 작업 ID를 반환합니다. `PATCH .../analyses/{a}/candidate`는 예상 revision을 검사하고 영향 출처만 재검증합니다. 표시 변경은 이전 검증·샘플을 승계합니다. `POST .../analyses/{a}/cancel`은 승인 전 후보와 진행 중인 분석 작업을 취소하고 프로젝트를 초안으로 되돌립니다.

### 최초 후보 승인과 수집 담당자 인계

`POST /control/v1/projects/{p}/analyses/{a}/approve`에 `{"candidate_revision":2}`를 보냅니다. 현재 후보의 포함 출처가 모두 검증되면 `202 {"job_id":"<change_job_id>"}`를 반환합니다. 같은 리비전을 다시 승인하면 같은 ID를 반환합니다. 이전 변경 종료 대기는 409 `PREVIOUS_CHANGE_PENDING`, 후보 버전 충돌은 409 `REVISION_CONFLICT`, 검증 미완료는 422입니다.

V4의 `approved_change`에는 승인 당시 후보 설정과 포함 출처별 불변 샘플 참조·원래 리비전·작업·시도를 보관합니다. 프로젝트 및 승인 연결은 APPLYING으로 전환합니다. 같은 트랜잭션에서 자식 작업과 `dataset.apply(BEGIN_CHANGE)` Outbox를 기록합니다. 발행기는 `ingestion-jobs`로 원래 자식 ID와 본문을 재전송합니다.

### 최초 변경과 수집 요청

`dataset.applied`의 자식 `job_id`, 프로젝트 및 상위 `change_job_id`를 승인 당시의 최초 변경 명령과 대조합니다. OPEN 성공을 확인한 뒤 승인 스냅샷의 v1 정의로 `schema.prepare`를 요청합니다. 준비 결과가 성공하면 승인된 연결을 공유 출처별로 묶어 `collection.execute`를 우선 수집 큐에 보냅니다. 최초 수집은 FULL 방식이며 출처별 실행 한도는 600초입니다. 시작 대기 시간은 `weavo.collection.start-window-seconds`로 설정합니다.

각 단계에서 결과 채택과 후속 작업·Outbox를 같은 트랜잭션에 기록합니다. 다른 이벤트 ID로 같은 작업의 결과가 와도 후속 작업은 한 번만 만듭니다. 준비가 실패하면 자식 작업에 실패 결과를 남기고 수집과 공개를 보류합니다. `end_confirmed_at`은 이후 END_CHANGE 성공과 실제 커밋 내역 동기화가 끝났을 때 기록합니다.

`./gradlew acceptanceTest -Pscenario=control-initial-open`으로 승인부터 스키마 준비 요청까지 검증합니다. `control-initial-collect`와 `control-prepare-failed`는 각각 두 출처의 최초 수집 명령과 준비 실패 시 수집 차단을 검증합니다.

`control-schema-check`는 최초 준비 결과가 늦을 때의 재전달을 검증합니다. Control은 Ingestion의 `GET /internal/v1/projects/{project_id}/schemas/1/prepared`를 서비스 인증으로 조회합니다. 공개 전 v1 정의에는 변경 작업 ID가 없어 일치해도 수집을 시작하지 않습니다. 조회 실패·불일치는 별도로 기록하며, 현재 변경이 여전히 준비 대기 중이면 원래 작업 ID와 본문으로 결과를 다시 요청합니다.

### 공개 프로젝트의 스키마 리비전 준비

기존 활성 출처 목록이 유지되는 `SCHEMA_REVISION`의 승인 후 처리를 지원한다. 승인 담당자가 현재 변경·후보 스냅샷과 `BEGIN_CHANGE`를 기록한 상태에서 시작한다. `OPEN` 결과와 새 스키마 준비 성공을 차례로 확인한 다음 출처별로 최대 300초의 `REVISION` 전체 수집을 요청한다. 수집 대상의 규칙과 버전은 승인한 후보를 사용한다.

준비 적재는 `PREPARE`로만 실행한다. 모든 연결에서 정상 레코드를 확인하면 V13의 `revision_preparation`을 `READY`로 기록한다. 0건이나 일부 실패 시 `END_CHANGE(ABANDONED)`를 발행하고 기존 공개 버전을 유지한다.

기본 5초마다 `RevisionWorker`가 전환을 기다리는 작업을 확인한다. 기존 쓰기가 끝나고 승인한 모든 연결의 준비 결과와 버전이 일치하면 `REPLACE`를 요청한다. 교체 성공이 확인되면 필드 규칙을 활성화한다. `END_CHANGE`의 `CLOSED`와 실제 교체 여부를 확인한 뒤 다음 변경을 허용한다. 결과가 불명확하면 기존 작업 ID와 본문을 유지한다. 작업 조회의 `active_schema_version`은 실제 교체 응답으로 확인한 버전을 표시한다.

`control-replace-result`, `control-reconcile`, `control-already-applied`, `control-schema-reconcile`로 전환과 재전달을 검증한다. `weavo.collection.revision-poll-ms`로 조회 주기를 조정할 수 있다.

`control-revision`, `control-guard`, `control-blocked`, `control-revision-fail`, `control-revise-user`는 승인 인계 상태를 테스트 DB에 구성해 검증한다. 현재 웹 승인 API는 `INITIAL`만 생성하므로 리비전 승인 전 과정과 Data API 실제 공개 상태는 별도 통합 검증이 필요하다.

### 수집 결과와 적재 요청

`collection.completed`는 원래 요청의 출처와 연결 목록, 수집 시도와 임대, 스키마·커넥터 버전이 모두 일치할 때 채택합니다. 연결별 정상 추출 수와 필수값 누락으로 제외한 수는 따로 기록합니다. 측정하지 못한 건수는 null로 둡니다.

유효한 스냅샷과 적재 후보가 있는 연결마다 `ingestion.execute`를 한 번만 기록합니다. 최초 APPEND는 상위 승인 변경 ID를 전달하고, 정기·수동 APPEND는 null을 전달합니다. NO_CHANGE로 끝나더라도 앞서 찾은 새 후보가 있으면 적재를 요청합니다. 새 후보가 없으면 이전 스냅샷을 유지합니다.

V5에서 수집 결과와 적재 작업의 연결, 종료 사유와 집계 열을 추가하고 Ingestion 응답을 워커의 S3 참조와 분리합니다. `./gradlew acceptanceTest -Pscenario=control-ingest-targets`로 연결별 적재 대상을 확인합니다. 같은 방법으로 `control-collection-result`, `control-no-change`, `control-no-candidates`, `control-skip-summary`를 실행합니다.

### 적재 결과와 최초 변경 종료

Control은 `ingestion.completed`를 APPEND 요청의 작업, 대상, 버전과 대조합니다. 같은 이벤트나 이미 처리한 자식 작업이 다시 도착하면 집계를 반복하지 않습니다. 적재가 필요한 연결은 해당 결과를 기다립니다. 적재가 끝나면 연결별 정상 추출 수와 실패 원인, 성공 시각을 반영합니다.

최초 변경은 성공한 출처를 유지합니다. 모든 연결이 종료 가능한 상태가 되면 `dataset.apply(END_CHANGE)`를 한 번 요청합니다. 복구나 재시도 판단이 남아 있으면 변경을 열어 둡니다. `dataset.applied`의 CLOSED 응답과 실제 커밋된 출처·적재 작업 목록을 대조한 뒤에만 다음 승인을 허용합니다. 일부 성공은 PARTIAL, 전체 실패는 FAILED로 구분하며 실패한 출처는 확인 필요 상태로 표시합니다.

`./gradlew acceptanceTest -Pscenario=control-ingest-result`로 적재 결과를 확인합니다. `control-scheduled-summary`, `control-initial-summary`, `control-initial-all-failed`, `control-end-result`로 진행 중인 적재, 일부 성공, 전체 실패 및 종료 응답을 각각 검증합니다.

### 최근 작업과 출처별 수집 이력

- `GET /control/v1/projects/{p}/jobs`는 소유한 프로젝트의 최근 작업을 최대 5건 반환합니다. `?project_source_id={s}`를 붙이면 해당 연결의 실제 수집 회차를 먼저 고른 뒤 생성 시각과 작업 ID 내림차순으로 정렬합니다.
- `GET /control/v1/jobs/{j}?project_id={p}`는 해당 프로젝트가 참여한 작업의 결과를 반환합니다. 같은 공유 출처를 쓰는 다른 프로젝트의 결과는 제외합니다.
- 수집 작업의 상태는 워커가 마친 결과입니다. 각 출처의 상태와 정상 추출 건수에는 필요한 적재 결과까지 반영합니다. 미측정 값은 `null`로 반환합니다.

`./gradlew acceptanceTest -Pscenario=control-recent`와 `./gradlew acceptanceTest -Pscenario=control-manual-scope`로 정렬, 권한, 참여 범위와 적재 전후 표시를 확인합니다.

### 수동 수집

`POST /control/v1/projects/{p}/collect`는 소유 프로젝트의 활성 출처 전체를, `POST /control/v1/projects/{p}/sources/{s}/collect`는 지정한 프로젝트 출처 하나를 접수합니다. 요청 본문은 없습니다. 202 응답의 `job_id`로 작업을 조회합니다. 프로젝트 전체 요청에 활성 출처가 없으면 409와 `NO_ACTIVE_SOURCES`를 반환합니다.

즉시 같은 회차에 합류할 수 없는 출처는 기존 수집과 적재가 끝날 때까지 기다립니다. 실제 발행에는 Ingestion의 공개 스키마·최신값 조회가 필요합니다. `WEAVO_INGESTION_ORIGIN`의 로컬 기본값은 `http://localhost:8084`이며 서비스 인증에는 `WEAVO_SERVICE_TOKEN`을 사용합니다. 조회 실패나 대상·버전 불일치는 다음 점검 때 재시도합니다. 최신값이 정상적으로 비어 있으면 FULL, 값이 있으면 INCREMENTAL로 요청합니다.

`./gradlew acceptanceTest -Pscenario=control-manual-project`로 기존 작업 합류를 확인합니다. 개별 예약, 활성 출처 없음, 우선 큐 발행과 조회 실패는 각각 `control-manual-source`, `control-manual-empty`, `control-manual-queue`, `control-latest-error`로 확인합니다.

### 정기 수집 요청

Control은 `collection-schedule-requests`에서 `collection.schedule.triggered`를 수신합니다. `source_id`와 UTC `scheduled_at`이 같은 신호는 한 번 처리합니다. 발행 전 조회가 실패하면 예약을 유지합니다. 활성 연결별로 수집 방식을 정한 뒤 정기 실행은 300초 제한으로 `collection-scheduled-jobs`에 발행합니다. 두 큐는 각각 `WEAVO_SCHEDULE_QUEUE`와 `WEAVO_SCHEDULED_QUEUE`로 지정합니다.

`./gradlew acceptanceTest -Pscenario=control-schedule`로 중복을 확인합니다. `control-slot`, `control-schedule-removed`, `control-scheduled`는 다음 회차, 비활성 출처의 지연 신호와 대상별 수집 방식을 검증합니다.

LocalStack을 실행하고 `WEAVO_QUEUE_TEST_AWS=http://127.0.0.1:4566`을 설정한 셸에서 `./gradlew test --tests '*LocalScheduleSignalTest' --rerun-tasks`를 실행하면 임시 큐에서 같은 신호를 두 번 수신한 뒤 큐 삭제 처리와 DB 예약 수를 확인합니다.

### 공유 출처 일정 관리

Control은 활성 공유 출처별로 `collect-{source_id}` 일정을 관리합니다. 첫 정기 실행은 미래 시각에 배정하고 이후 12시간마다 반복합니다. 프로젝트 추가와 수동 수집은 같은 일정을 유지합니다. 마지막 연결이 해제되면 일정을 삭제합니다.

로컬 프로필에서는 LocalStack의 기본 그룹과 개발용 큐·역할 ARN을 사용합니다. `WEAVO_SCHEDULER_ENABLED=false`로 일정 관리를 끌 수 있습니다. 다른 환경에서 활성화하려면 `WEAVO_SCHEDULER_ENABLED=true`와 `WEAVO_SCHEDULE_GROUP`, `WEAVO_SCHEDULE_QUEUE_ARN`, `WEAVO_SCHEDULE_ROLE_ARN`을 설정합니다. 그룹과 실행 역할은 미리 준비합니다. 전송 재시도 기본값은 3회, 최대 이벤트 경과 시간은 3600초입니다. 운영 정책에 맞춰 `weavo.scheduler.max-retries`와 `weavo.scheduler.max-event-age-seconds`로 설정합니다.

`./gradlew acceptanceTest -Pscenario=control-register`로 등록 요청을 검증합니다. 위 LocalStack 환경 변수를 설정한 후 `./gradlew test --tests '*LocalSchedulerTest' --rerun-tasks`를 실행하면 임시 큐와 일정을 사용해 실제 등록·조회·변경·삭제를 검증합니다.

### 0건 출처 재확인 요청

로그인한 소유자는 `POST /control/v1/projects/{p}/sources/{s}/recheck`로 목록 또는 정상 추출 0건인 연결의 재확인을 요청한다. `s`는 프로젝트 출처 ID다. 본문 없이 보내며 202 응답의 `job_id`, `analysis_id`로 접수 상태를 조회한다. 같은 연결의 요청이 진행 중이면 같은 ID를 반환한다. 접근할 수 없는 프로젝트나 연결은 404, 재확인 가능한 0건 문제 또는 승인 설정이 없으면 409다.

이전 변경이 닫히지 않았으면 `current_recheck`에 접수를 표시하고 분석 요청을 보류한다. 종료 확인 후 같은 문제와 승인 설정이 유효한 경우에만 단일 출처의 `analysis.execute`를 발행한다. 문제가 이미 해결되었거나 설정이 바뀌면 대기 작업을 취소한다. 기존 공개 데이터와 수집 일정은 유지한다. `control-recheck-wait`는 접수부터 이전 변경 종료 후 발행까지 검증한다.

### 이미 공개된 출처의 재확인 결과

운영 중인 v1 출처의 검증이 성공하고 공개 스키마와 승인된 정의가 같으면 요청한 연결의 반복 수집을 예약한다. 새 변경은 열지 않는다. 최초 승인 이후 0건이라 공개하지 못한 연결은 아래의 변경 재개 절차를 따른다.

검증 전에 시작된 실행은 재확인 결과로 사용하지 않는다. 다음 실행에서 활성 규칙과 최신값을 조회하고 해당 연결의 적재까지 기다린다. 접수 응답과 `current_recheck`는 처리 중 같은 ID를 유지한다. 검증 또는 수집에 실패하면 기존 공개 데이터와 해당 문제 표시를 유지한다.

### 최초 승인 출처의 재확인 결과

`control-recheck`와 `control-recheck-published`는 0건 때문에 공개하지 못한 연결의 재개를 검증한다. 현재 분석 시도와 승인 정의를 대조하고 검증을 통과한 샘플을 읽은 후, 그 출처만 대상으로 새 변경을 연다. 분석이 실패하거나 승인 규칙이 달라진 경우 이전 데이터와 문제 표시를 유지한다.

- 공개 전에는 `INITIAL`로 v1 준비 확인을 거쳐 다시 수집하고 `APPEND`한다.
- 일부 출처가 이미 공개됐으면 공개 스키마와 기존 승인이 일치하는지 확인한다. `SOURCE_CHANGE`의 추가 대상 한 건을 열어 수집한 후 `APPROVED_SOURCE_APPEND`한다. 추가 실패로 기존 공개 출처를 내리지 않는다.
- 분석 결과가 확정돼도 후속 변경의 종료를 확인할 때까지 같은 접수 번호를 조회할 수 있다. 적재가 커밋된 연결의 종료가 확인돼야 해당 문제를 해제한다.

### 최초·리비전 수집 중 규칙 복구

V16부터 최초 수집과 리비전 준비 중 필드 규칙이 깨지면 진행 중인 변경을 유지합니다. 실패한 연결의 승인 스키마와 샘플로 복구 후보를 검증하고, 같은 변경에서 `SET_CONNECTOR_REVISION`을 `guard_scope=CHANGE`로 요청합니다. 성공 결과에서 변경 ID, 연결, 스키마 버전과 새 커넥터 버전을 확인한 뒤 해당 연결만 새 FULL 작업으로 다시 수집합니다. 리비전의 공개 규칙은 REPLACE 성공 전까지 유지합니다.

승인 샘플이 없거나 검증에 실패한 경우, 또는 공유 이동 규칙에 영향을 받는 다른 연결의 기준을 확인할 수 없는 경우에는 자동 적용하지 않습니다. 사용자 검토가 필요하면 진행분을 확인하고 변경을 종료합니다. 기존 공개 출처는 아래 ACTIVE 복구 경로를 사용합니다.

`ControlFlowTest`에서 승인 API부터 전체 수집과 교체 종료, 복구 전후의 버전 불일치, 결과 중복 수신과 동기화 실패를 검증합니다.

### 공개 출처의 복구 분석 요청

`RepairRequests.dispatch(sourceId)`는 수동·정기 수집과 후속 적재를 마친 뒤 미해결 오류를 확인한다. 공유 목록 이동 오류는 활성 연결 전체를, 필드 및 개별 상세 화면 오류는 해당 연결만 대상으로 한다. 공개 스키마와 최신값 조회가 실패하면 다음 호출까지 보류한다. 최신값이 0건인 연결은 승인 샘플을 사용하고 이마저 없으면 확인이 필요하다고 기록한다.

복구 분석 결과를 받으면 요청·임대와 현재 대상이 일치하는지 확인하고 샘플을 검증한다. 검증을 통과한 후보는 `VERIFIED`로 보관한다. 공유 탐색 실패 시 필드 검토 근거가 확인된 연결은 별도로 표시하며, 스키마 변경이 필요한 커넥터는 승인 대기로 남긴다. 이 단계에서는 운영 규칙을 변경하거나 문제를 해결 처리하지 않는다.

`RepairWorker`는 작업 발행이 켜져 있을 때 공개 출처의 오류와 검증된 후보를 조회한다. 공유 탐색은 검증된 연결 전체의 이동 규칙을 갱신한다. 개별 커넥터는 Ingestion의 활성 버전 변경 성공을 확인한 뒤 해당 연결만 갱신한다. 최신값을 다시 조회하고 우선순위 큐로 재수집을 요청한다. 정상 수집과 필요한 적재를 모두 확인한 뒤 해당 회차 문제를 닫는다.

V12까지 적용한 PostgreSQL에서 `control-navigation`, `control-navigation-review`, `control-navigation-recover`, `control-missing-baseline`, `control-connector`, `control-connector-wait`, `control-connector-review`, `control-connector-sync`, `control-connector-result`로 확인할 수 있다. `weavo.jobs.dispatch-enabled=false`로 자동 호출을 끌 수 있다. 기본 조회 주기는 `weavo.collection.repair-poll-ms=5000`이다.

### 수집 재시도와 적재 결과 재확인

스냅샷이 없는 최초·수동·정기 수집에서 모든 대상이 실패하고 최상위 오류가 재시도 가능한 `SITE_UNAVAILABLE`, `BROWSER_FAILED`, `SNAPSHOT_WRITE_FAILED` 중 하나이면 남은 시간 내에 한 번만 새 수집을 요청한다. 중단 사유는 `TECHNICAL_FAILURE`여야 하며 대상별 오류와 충돌하거나 차단된 경우에는 요청하지 않는다. 원래 작업과 결과는 보존하고, 변경·수동 요청과 정기 예약은 다음 수집으로 이어진다. 수집기가 재시도 불가로 표시한 실패는 그대로 확정한다.

유효한 스냅샷의 적재 결과가 미확정이면 기존 발행기가 같은 작업 ID와 스냅샷 참조, 적용 규칙으로 적재를 재요청한다. 실패 결과까지 확정된 적재는 같은 작업으로 다시 실행되지 않는다. `control-transient`, `control-read-again`은 이 두 경로를 검증한다.

### 0건 확인과 알림

목록 자체가 비면 해당 수집에 참여한 연결들에 `EMPTY_LIST`를 기록합니다. 특정 연결에서만 정상 추출이 0건이면 그 연결에 `EMPTY_EXTRACTION`을 기록합니다. 기존 데이터와 정기 일정은 유지하며, 신규 데이터가 없다는 뜻의 `NO_CHANGE`는 0건으로 처리하지 않습니다.

알림을 켠 프로젝트에는 같은 미해결 문제당 발송 대기를 한 건만 만듭니다. 메일 공급자가 정해지면 `IssueNotifications.Sender`를 빈으로 등록합니다. 공급자는 소유자 계정 ID로 수신자를 확인하고 지원하는 경우 문제 ID를 멱등 키로 사용합니다. 공급자가 없는 환경에서는 발송 대기 상태를 유지합니다. `weavo.notifications.max-attempts`의 기본값은 최초 발송을 포함해 3회이고 `weavo.notifications.poll-ms`는 5000입니다.

`./gradlew acceptanceTest -Pscenario=control-zero-list`로 확인합니다. `control-zero-values`, `control-late-issue`는 연결별 범위와 순서 변경을, `control-notify`는 메일 발송 대역의 오류 후 재시도와 적재 결과 유지를 검증합니다.

### 공개 프로젝트의 리비전 후보 승인

활성 출처 전체로 `schema_revision` 분석을 시작하면 현재 공개 필드와 활성 커넥터를 복사하고 재검증을 요청합니다. 후보 편집과 검증 중에는 기존 공개 버전을 유지합니다. 모든 포함 출처의 검증이 통과하면 현재 후보 revision으로 승인할 수 있습니다. 승인은 공개 버전과 활성 규칙을 다시 대조한 뒤 다음 스키마 버전의 `BEGIN_CHANGE`를 기록합니다. 동일 승인은 같은 변경 작업 ID를 반환합니다.

### 저장된 복구 후보 승인

구조 변경이 필요한 개별 커넥터 복구가 검증을 통과하면 소유자는 기존 분석 ID로 후보와 샘플을 조회하고 승인할 수 있습니다. 같은 프로젝트에 검증할 활성 출처가 더 있으면 첫 승인 요청은 전체 후보로 확장한 뒤 409와 새 revision을 반환합니다. 추가 출처 검증이 끝나면 후보를 다시 확인해 새 revision으로 승인합니다. 승인 전에는 공개 규칙을 유지하며, 승인 후에는 기존 리비전 수집 절차를 따릅니다.

### 공유 탐색 실패의 프로젝트별 스키마 검토

프로젝트 작업 이력에 `PROJECT_SCHEMA_REVIEW_REQUIRED`가 표시되면 `POST /control/v1/projects/{p}/analyses`에 `mode=schema_revision`, 해당 `review_job_id`, 프로젝트의 전체 활성 `project_source_ids`를 보냅니다. 현재 공개 스키마와 활성 규칙에서 후보를 시작합니다. 실패 샘플은 원래 검토에 남고, 후보는 새 분석 ID로 재검증·편집·승인을 거칩니다. 같은 프로젝트와 검토 작업의 동일 요청은 최초 결과를 돌려줍니다.
