# data 서비스

[전체 흐름과 담당 서비스](../../docs/backend-architecture.md) → [이 서비스의 구현 순서·클래스·HTTP 목록](ARCHITECTURE.md)

Java 21과 Docker Compose의 로컬 PostgreSQL이 필요합니다. [로컬 실행 안내](../../docs/local-setup.md)에 따라 인프라를 시작하고 저장소 루트에서 `sh infra/local/prepare-test-databases.sh`를 한 번 실행합니다. 아래 명령은 이 서비스 디렉터리에서 실행합니다.

```bash
../ingestion/gradlew -p ../ingestion test --tests '*IngestionApplicationTests'
./gradlew bootRun
./gradlew test
./gradlew spotlessCheck
```

기본 포트는 8083이며 `GET /actuator/health`로 상태를 확인합니다. 로컬 설정은 `src/main/resources/application-local.properties`에 있습니다. 환경 변수 `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `SERVER_PORT`로 변경할 수 있습니다. 로컬이 아닌 환경에서는 커서 서명용 `WEAVO_CURSOR_SECRET`(32바이트 이상, 모든 인스턴스가 같은 값)이 없으면 시작하지 않습니다. 인증·권한 확인과 사용자 필드 연산자 규칙을 제공합니다. Data는 HTTP로 요청을 받습니다.

## 첫 작업과 검증

첫 명령이 테스트 DB에 마이그레이션을 적용합니다. 개발 DB에는 Ingestion을 먼저 기동합니다. [Ingestion 소유 SQL](../ingestion/src/main/resources/db/migration/V1__project_data.sql)과 [조회 계약](../../docs/contracts/openapi/data.json)을 함께 확인합니다. 조회 시 같은 트랜잭션에서 공개 버전과 레코드를 읽고 미공개 준비 데이터를 제외합니다. [DataAccessFilter](src/main/java/com/weavo/data/access/DataAccessFilter.java)는 외부 X-API-Key를 GET 레코드 목록·단건에만 허용합니다. 웹 조회와 키 관리는 사용자 JWT를 사용합니다. [ProjectKeys](src/main/java/com/weavo/data/access/ProjectKeys.java)는 프로젝트·비밀값 해시·폐기 여부를 확인합니다. 발급 시 충분한 난수로 생성한 비밀값을 같은 방식으로 해시합니다. Redis는 키별 60초당 60회 제한과 마지막 사용 시각을 기록합니다. Control에 보내는 값은 검증된 사용자 또는 키 ID와 접근 범위입니다. [인증 연결](../../docs/local-setup.md#인증-연결)을 참고합니다.

키 발급·목록·폐기는 [KeyManagementTest](src/test/java/com/weavo/data/key/KeyManagementTest.java)에서 실제 DB와 함께 확인합니다. 레코드 단건 조회는 [RecordDetailTest](src/test/java/com/weavo/data/record/RecordDetailTest.java), 목록·필터·정렬은 [RecordListTest](src/test/java/com/weavo/data/record/RecordListTest.java), 페이지 이동은 [RecordCursorTest](src/test/java/com/weavo/data/record/RecordCursorTest.java), source_id 조건은 [RecordSourceTest](src/test/java/com/weavo/data/record/RecordSourceTest.java)에서 확인합니다. [DataSecurityTest](src/test/java/com/weavo/data/access/DataSecurityTest.java)에서 인증 통과와 거절을 확인할 수 있습니다.

## 코드 구조

기능별 패키지를 먼저 나누고 그 안에 필요한 책임을 둡니다. 아래 `record`는 데이터 조회 관련 코드를 배치할 출발점이며, `domain/FieldFilter.java`에서 사용자 필드 타입별 허용 연산을 확인할 수 있습니다. 실제 클래스와 하위 패키지는 구현에 맞춰 추가합니다.

```text
src/main/java/com/weavo/data/
├── DataApplication.java
└── record/
    ├── api/  # HTTP 요청·응답 및 DTO
    ├── application/  # 유스케이스 실행과 처리 순서 조정
    ├── domain/  # 업무 규칙과 도메인 모델
    └── infrastructure/  # DB·SQS·S3 등 외부 연동 구현
```

- 계층은 필요한 만큼만 사용합니다. DTO, Repository, 이벤트 리스너 등은 관련 기능과 책임에 맞춰 추가합니다.
- `infrastructure`에 외부 시스템 연결을 두고 애플리케이션 로직과 구분합니다. 공통 코드는 여러 기능에서 실제로 사용할 때 분리합니다.
- 테스트는 `src/test/java`에 해당 기능과 대응하는 패키지로 작성합니다. 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)를 참고하세요.

## 파일 배치 예시

아래는 **프로젝트 데이터 조회 기능을 구현할 때의 가상 예시**입니다. 이 이름의 파일이나 실제 API·메시지 수신 기능이 이미 존재한다는 뜻은 아닙니다.

```text
record/
├── api/
│   ├── RecordController.java
│   └── RecordResponse.java
├── application/
│   └── RecordService.java
├── domain/
│   └── Record.java
└── infrastructure/
    └── RecordQuery.java
```

HTTP 요청 → `api`의 Controller → `application`의 Service → 필요한 도메인 규칙과 저장소 → 응답 DTO 순서로 이어질 수 있습니다. 구현이 단순하면 불필요한 클래스를 만들지 않습니다. 다른 기능은 같은 서비스 패키지 아래 별도의 기능 폴더로 추가할 수 있습니다.

테스트는 예를 들어 `src/test/java/com/weavo/data/record/`에 대응시킵니다. Controller는 HTTP 경계, Service는 처리 결과, 저장소는 실제 쿼리·DB 동작을 검증하며 필요한 범위의 테스트를 선택합니다. 현재 존재하는 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)에 따로 정리되어 있습니다.

## DB 스키마 변경

Data와 Ingestion은 `weavo_data`를 공유합니다. 테이블 변경 SQL과 Flyway 실행은 Ingestion에서만 관리합니다. Data에는 Flyway 실행 설정을 두지 않으며 DB 구조가 준비된 후 그 구조에 맞춰 조회 기능을 구현합니다.
