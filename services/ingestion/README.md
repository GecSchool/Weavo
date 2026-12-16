# ingestion 서비스

[전체 흐름과 담당 서비스](../../docs/backend-architecture.md) → [이 서비스의 구현 순서·클래스·HTTP 목록](ARCHITECTURE.md)

Java 21과 Docker Compose의 로컬 PostgreSQL이 필요합니다. [로컬 실행 안내](../../docs/local-setup.md)에 따라 인프라를 시작하고 저장소 루트에서 `sh infra/local/prepare-test-databases.sh`를 한 번 실행합니다. 아래 명령은 이 서비스 디렉터리에서 실행합니다.

```bash
./gradlew bootRun
./gradlew test
./gradlew spotlessCheck
```

기본 포트는 8084이며 `GET /actuator/health`로 상태를 확인합니다. 로컬 설정은 `src/main/resources/application-local.properties`에 있습니다. 환경 변수 `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `SERVER_PORT`로 변경할 수 있습니다. 쓰기 모드 규칙은 단독으로 검증할 수 있습니다. 운영 메시지 소비와 데이터 쓰기는 후속 구현입니다.

## 첫 작업과 검증

[공지 수신 예제와 실행 순서](EXAMPLE.md)를 먼저 확인합니다. [테스트 입력](src/test/resources/notices/)에는 메시지, manifest, 목록과 상세 HTML이 있습니다. [데이터 SQL](src/main/resources/db/migration/V1__project_data.sql)에서 스키마 버전, 공개 상태, receipt와 결과 Outbox를 확인합니다. 실제 저장 구현 시 변경과 receipt·결과 발행 예약을 하나의 트랜잭션으로 묶습니다.

## 코드 구조

기능별 패키지를 먼저 나누고 그 안에 필요한 책임을 둡니다. 아래 `collection`은 수집 결과 적재 관련 코드를 배치할 출발점이며, `domain/WriteMode.java`에서 적재 방식별 변경 조건을 확인할 수 있습니다. 실제 클래스와 하위 패키지는 구현에 맞춰 추가합니다.

```text
src/main/java/com/weavo/ingestion/
├── IngestionApplication.java
└── collection/
    ├── application/  # 유스케이스 실행과 처리 순서 조정
    ├── domain/  # 업무 규칙과 도메인 모델
    └── infrastructure/  # DB·SQS·S3 등 외부 연동 구현
```

- 계층은 필요한 만큼만 사용합니다. DTO, Repository, 이벤트 리스너 등은 관련 기능과 책임에 맞춰 추가합니다.
- `infrastructure`에 외부 시스템 연결을 두고 애플리케이션 로직과 구분합니다. 공통 코드는 여러 기능에서 실제로 사용할 때 분리합니다.
- 테스트는 `src/test/java`에 해당 기능과 대응하는 패키지로 작성합니다. 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)를 참고하세요.
- SQS 메시지 수신은 필요할 때 해당 기능의 `infrastructure`에 두고, 실제 적재 흐름을 `application`으로 전달합니다. 아직 메시지 소비 로직은 없습니다.

## 파일 배치 예시

아래는 **수집 결과 적재 기능을 구현할 때의 가상 예시**입니다. 이 이름의 파일이나 실제 API·메시지 수신 기능이 이미 존재한다는 뜻은 아닙니다.

```text
collection/
├── application/
│   └── IngestionService.java
├── domain/
│   └── CollectionSnapshot.java
└── infrastructure/
    ├── CommandListener.java
    └── SnapshotReader.java
```

메시지 수신부가 `application`의 적재 서비스를 호출하고, 서비스가 도메인 규칙과 스토리지·DB 접근을 조합하는 방식으로 구현할 수 있습니다. 구현이 단순하면 불필요한 클래스를 만들지 않습니다. 다른 기능은 같은 서비스 패키지 아래 별도의 기능 폴더로 추가할 수 있습니다.

테스트는 예를 들어 `src/test/java/com/weavo/ingestion/collection/`에 대응시킵니다. Controller는 HTTP 경계, Service는 처리 결과, 저장소는 실제 쿼리·DB 동작을 검증하며 필요한 범위의 테스트를 선택합니다. 현재 존재하는 학습용 코드는 [EXAMPLE.md](EXAMPLE.md)에 따로 정리되어 있습니다.

## DB 스키마 변경

이 서비스가 사용하는 DB의 테이블 구조는 `src/main/resources/db/migration/`의 Flyway SQL로 관리합니다. Spring 실행 시 적용되지 않은 SQL을 순서대로 실행합니다. 초기 테이블은 V1에 정의되어 있습니다.

다음 변경은 새 버전의 SQL로 작성합니다. 이미 공유 환경에 적용된 파일은 수정하지 않고 새 버전을 추가합니다.

`spring.jpa.hibernate.ddl-auto=none`으로 유지하며 테이블 자동 생성은 하지 않습니다. 로컬 PostgreSQL은 프로젝트 루트의 `docs/local-setup.md`를 참고하세요.

`weavo_data`의 스키마 변경은 Ingestion만 관리합니다. Data API에는 Flyway 실행을 추가하지 않습니다.
