# 백엔드 개발 지도

처음에는 **한 프로젝트가 공지 두 곳을 등록하고 한 곳에서만 데이터를 얻는 경우**를 따라간다. 프로젝트 상세가 열리는 시점, 분석 후보가 보이는 시점, 데이터가 공개되는 시점이 각각 다르다.

## 공동 담당과 연결 지점

- **서채원·김어령**은 Auth와 Control을 함께 개발한다. 인증한 사용자가 자기 프로젝트를 만들고 분석·수집·복구 상태를 확인하는 흐름까지 두 사람이 함께 검증한다.
- **김다은·박민서**는 Ingestion과 Data를 함께 개발한다. 적재한 데이터가 올바른 공개 버전에서만 조회되고, 웹과 외부 키의 권한이 구분되는지 함께 검증한다.
- **도학규**는 [Analysis](../services/analysis/README.md)·[Crawler](../services/crawler/README.md)와 [프론트엔드 전체](../apps/web/README.md)를 맡는다. 웹은 Auth·Control·Data의 공개 API를 사용한다. 분석과 수집은 Control이 작업으로 요청한다.

각 조는 자신이 맡은 두 서비스의 문서를 함께 읽는다. [주차별 계획](development-schedule.md)은 담당 조와 작업 영역을 기준으로 정리했다.

| 맡은 서비스 | 가장 먼저 읽을 코드 | 다음에 구현할 한 단위 |
|---|---|---|
| [Auth](../services/auth/ARCHITECTURE.md) | AccountStatusService → VerificationWindowTest | 가입 번호 발송과 확인을 Redis에서 한 발급 건으로 처리 |
| [Control](../services/control/ARCHITECTURE.md) | ProjectLookupTest → ProjectController → ProjectService | 분석 결과 채택과 후보·샘플 조회 |
| [Ingestion](../services/ingestion/ARCHITECTURE.md) | NoticeSnapshotExampleTest → WriteModeTest → IngestionServiceTest → DatasetApplyTest | 내부 조회, 변경 시작·종료, 스키마 준비, 스냅숏 적재, 데이터 적용·삭제 구현됨. 다른 서비스와 실제 연결 확인 |
| [Data](../services/data/ARCHITECTURE.md) | DataSecurityTest → DataAccessFilter → FieldFilterTest | 소유자의 키 관리와 공개 레코드 단건 조회 |

**현재와 목표를 구분하는 법**  아래 흐름과 호출 이름은 목표 설계다. 서비스별 HTTP 표의 ‘연결’은 실제 핸들러가 있다는 뜻이다. ‘예정’은 구현할 책임을 제안한 것으로, 인증 필터나 테스트 전용 컨트롤러만 있으면 예정으로 둔다. 독립 규칙의 단위 테스트가 통과해도 서비스 연동이 완료된 것은 아니다. 이름은 내부 코드 예시이며 외부 계약은 [OpenAPI·AsyncAPI](contracts/README.md)를 따른다.

## 공지 두 곳을 등록하면

```mermaid
sequenceDiagram
    participant Web as 웹
    participant C as Control
    participant A as Analysis
    participant W as Crawler
    participant I as Ingestion
    participant D as Data
    Web->>C: 프로젝트 생성 후 출처 ID 조회
    Web->>C: 두 연결로 분석 시작
    C-)A: analysis.execute
    A--)C: analysis.completed (후보와 S3 참조)
    Web->>C: 후보와 샘플 조회 후 검증된 revision 승인
    C-)I: dataset.apply (BEGIN_CHANGE)
    I--)C: dataset.applied (OPEN)
    C-)I: schema.prepare
    I--)C: schema.prepared
    loop 공유 출처별 최초 수집
        C-)W: collection.execute
        W--)C: collection.completed
        alt 적재 가능
            C-)I: ingestion.execute
            I--)C: ingestion.completed
        else 정상 추출 0건
            C->>C: 연결별 문제 표시
        end
    end
    C-)I: dataset.apply (종결을 결정한 경우 END_CHANGE)
    I--)C: dataset.applied (실제 반영 결과)
    Web->>D: 공개 버전 레코드 요청
    D->>C: 프로젝트 접근 및 출처 확인
    D-->>Web: 공개된 데이터와 메타데이터
```

그림의 비동기 화살표는 큐를 통한 요청·결과다. 출처마다 독립적으로 성공할 수 있다. 첫 출처의 최초 적재가 성공하면 그 데이터는 공개된다. 둘째 출처가 정상 추출 0건이면 그 연결에만 문제가 남는다. **기존 공개 버전을 교체하는 경우**에는 두 출처를 모두 준비하기 전까지 기존 버전을 제공한다. 변경 종료가 공개를 대신하지 않는다.

## 흐름별 구현 위치

번호는 [전달 흐름 3절](service-message-flows.md)과 대응한다. 같은 번호의 [메시지 명세 15절](service-message-contracts.md)에서 전송 조건을 보고, 상세 제약은 16~23절까지 확인한다. 표에서 호출하는 클래스는 아래 서비스별 문서의 구현 단위다.

| 흐름 | 시작점 | 담당 코드 | 종료 조건 또는 분기 |
|---|---|---|---|
| 3.1 초기 분석과 공통 스키마 추천 | 프로젝트 생성 → 연결 ID 조회 → INITIAL | Control · ProjectCreationService, AnalysisService | 생성과 분석을 분리한다. Analysis가 출처별 결과를 종합하고 Control이 현재 후보와 샘플 참조를 채택한다. |
| 3.2 실패 출처 재시도와 제외 | 실패 출처 선택 또는 제외 | Control · CandidateService | RETRY_SOURCE는 한 연결만 재분석한다. 성공 시 수동 편집을 보존하고 제외 변경은 필요한 출처만 재검증한다. |
| 3.3 후보 수정과 재검증 및 승인 | 후보 편집 → 승인 또는 취소 | Control · CandidateService, ChangeService | expected_revision 충돌은 409. 승인에는 현재 검증·삭제 영향·이전 변경 종료를 재확인한다. 수정 후 도착한 옛 결과는 폐기한다. |
| 3.4 승인 후 최초 수집 | 최초 승인 | Control · ChangeService → Ingestion · DatasetService, SchemaService, IngestionService | BEGIN_CHANGE 확인 → v1 준비 성공 → 출처별 FULL → APPEND. 첫 성공부터 공개한다. 전부 실패하면 미공개다. |
| 3.5 정기 반복 수집 | 정기 신호 | Control · CollectionService → Crawler → Ingestion | 활성 연결별 최신값을 조회하고 공유 수집한다. 새 후보가 있으면 NO_CHANGE여도 적재를 기다린다. |
| 3.6 프로젝트와 출처의 수동 수집 | 프로젝트 또는 출처 수동 요청 | Control · CollectionService, JobQuery | 참여 중인 실제 회차에만 합류한다. 나머지는 다음 회차에 연결하고 대상별 필요한 적재까지 집계한다. |
| 3.7 접근과 시스템 오류 처리 | 차단·일시 오류·저장 실패 | Control · IssueService, JobService | 차단은 재접속하지 않는다. 일시 장애는 단계별 재시도하고 유효 스냅샷이 있으면 적재만 재시도한다. |
| 3.8 공유 이동 규칙 자동 복구 | 공유 목록 이동 실패 | Control · RecoveryService → Analysis | REPAIR_NAVIGATION은 공유 출처 기준으로 검증한다. 안전한 규칙만 반영하고 추가 승인이 필요한 프로젝트만 별도로 분석한다. |
| 3.9 필드 커넥터와 파싱 오류 복구 | 프로젝트 필드 실패 | Control · RecoveryService → Analysis → Ingestion | REPAIR_CONNECTOR는 해당 연결만 처리한다. 기존 적재 종료 후 revision 동기화와 재수집까지 확인한다. |
| 3.10 수집 결과 0건과 사용자 재확인 | 정상 추출 0건 | Control · IssueService, RecoveryService | 문제를 열고 RECHECK_SOURCE 또는 승인된 삭제로 이어진다. 미측정·중복 제외 후 신규 0건과 구별한다. |
| 3.11 기존 프로젝트에 출처 추가 | 기존 프로젝트에 연결 추가 | Control · CandidateService → Analysis → Ingestion | ADD_SOURCE는 기존 필드에 매핑한다. 구조가 같고 공개된 경우 승인된 새 출처만 APPROVED_SOURCE_APPEND로 공개한다. |
| 3.12 출처 삭제만 있는 변경 | 삭제 전용 후보 | Control · ChangeService → Ingestion · DatasetService | 영향 조회·승인 후 UPDATE_SOURCES. 마지막 연결 삭제도 스키마를 유지하고 다른 프로젝트는 건드리지 않는다. |
| 3.13 스키마 변경과 복합 변경의 적용 | 구조 변경 또는 복합 변경 | Control · ChangeService → Ingestion · DatasetService | 새 버전은 모든 PREPARE 성공 후 REPLACE한다. 같은 버전이면 모든 추가 성공 뒤 삭제한다. 종료 결과로 실제 적용분을 맞춘다. |
| 3.14 회원 인증과 계정 기본 설정 | 가입·로그인·내 정보·초기화 | Auth · VerificationService, SessionService, AccountService | 가입 증명과 초기화 증명을 분리한다. 쿠키 회전, CSRF와 기존 세션 폐기를 함께 확인한다. |
| 3.15 웹과 외부 애플리케이션의 데이터 조회 | 웹 또는 외부 조회 | Data · RecordService → Control · ProjectAccess | 웹 JWT와 외부 키를 구분한다. 권한 확인 뒤 공개 버전의 데이터와 출처만 반환한다. |
| 3.16 프로젝트 전체 삭제 | 프로젝트 삭제 | Control · ProjectDeletionService → Ingestion · ProjectDataDeletionService | 202는 접수다. 늦은 쓰기를 막고 데이터·키·객체·일정을 정리한다. 공유 객체는 남은 참여자를 보존한다. |
| 3.17 회원 탈퇴와 소유 프로젝트 정리 | 회원 탈퇴 | Auth · WithdrawalService ↔ Control · AccountDeletionService | 먼저 접근을 차단한다. Control 접수 후 202, 프로젝트 정리 후 Auth 완료 통지까지 재처리한다. |
| 3.18 프로젝트 설정과 키 및 알림 운영 | 설정 변경·키 관리·알림 | Control · ProjectService, IssueService / Data · KeyService | 수집 목적은 유지한다. 키 원문은 생성 때만 제공하고 이메일 설정과 무관하게 문제를 기록한다. |
| 3.19 중복 전달과 작업 중단의 복구 | 재전달·작업 중단 | Control · JobService / Ingestion · ReceiptService | 작업 시도권과 쓰기 영수증을 구분한다. 같은 결과는 같은 event_id로 재발행하고 후속 작업을 중복 생성하지 않는다. |
| 3.20 공유 출처의 일정 등록과 실행 | 공유 출처 활성화·해제 | Control · ScheduleService ↔ Scheduler | 출처당 일정 하나를 관리한다. 응답 유실 시 실제 설정을 조회하고 마지막 활성 연결 해제 시 정리한다. |

## 메시지를 받는 쪽

[메시지 원문](service-message-contracts.md)의 절 번호다. 큐 이름은 [서비스별 AsyncAPI](contracts/asyncapi/)와 환경 설정을 사용한다. 외부 HTTP와 달리 아래 표는 생산자·소비자 방향을 표시한다. 파서 실행은 동기 HTTP이며 [ParserServer.handle](../services/parser-executor/src/main/java/com/weavo/parser/ParserServer.java)이 `POST /internal/v1/parser:execute`를 받는다. Analysis·Crawler·Ingestion의 필드 추출 단계에서 필요한 경우 호출한다.

| 메시지 | 생산자 → 소비자 | 명세 | 소비 측 책임 |
|---|---|---|---|
| `collection.schedule.triggered` | scheduler → control | 7.1 | ScheduleService.trigger |
| `analysis.execute` | control → analysis | 6.1 | Analysis 작업 수신 |
| `analysis.completed` | analysis → control | 6.2 | AnalysisService.accept |
| `collection.execute` | control → crawler | 7.2 | Crawler 작업 수신 |
| `collection.completed` | crawler → control | 7.3 | CollectionService.accept |
| `schema.prepare` | control → ingestion | 18.1 | SchemaService.prepare |
| `schema.prepared` | ingestion → control | 18.1 | ChangeService.onSchemaPrepared |
| `ingestion.execute` | control → ingestion | 8.1 | IngestionService.ingest |
| `ingestion.completed` | ingestion → control | 8.2 | CollectionService.onIngested |
| `job.issue.detected` | crawler/ingestion → control | 9.1 | IssueService.observe |
| `dataset.apply` | control → ingestion | 10.1 | DatasetService.apply |
| `dataset.applied` | ingestion → control | 10.2 | ChangeService.onApplied |
| `project-data.delete` | control → ingestion | 16.4 | ProjectDataDeletionService.delete |
| `project-data.deleted` | ingestion → control | 16.4 | ProjectDeletionService.onDeleted |

- **사용자 명령**은 권한·현재 상태를 확인하고 업무 변경, job, 전송할 명령 원본을 한 트랜잭션으로 남긴다. 커밋 후 Outbox 발행기가 재시도한다. Scheduler 신호는 독립 형식이며 가입 메일·권한 확인·작업 선점은 위 메시지로 바꾸지 않는다.
- **Analysis·Crawler 결과**는 Control이 현재 시도·기한·revision·대상을 대조한다. [S3 객체](s3-storage-contract.md)의 소유·경로·본문을 잠금 밖에서 확인하고 쓰기 시 재검사한다. 수신 기록·상태 전환·후속 발행 예약을 함께 커밋한다. 중간 문제 보고만으로 작업을 닫지 않는다.
- **Ingestion 쓰기**는 같은 job의 요청 해시와 처리 기록을 재확인한다. 데이터·처리 기록·결과 Outbox를 함께 확정한다. DB 커밋 전에는 큐 메시지를 삭제하지 않는다. 결과 재발행 시 원본 envelope와 event_id를 보존한다.
- **조회**는 Control DB의 소유자·연결과 Data DB의 공개 스키마·레코드를 구분한다. Ingestion이 Data DB 마이그레이션을 소유한다. Control에서 해당 DB로 직접 조인하지 않는다.

## 내 코드 한 곳에서 시작하기

[흐름 테스트 시작하기](backend-flow-tests.md)에서 담당 서비스의 입력·기대 결과와 개별 실행 방법을 확인한다.

Java 21로 저장소 루트에서 맡은 서비스 명령만 실행한다. 아래 네 테스트는 실제 메일이나 AWS 요청 없이 규칙을 확인한다.

```bash
services/auth/gradlew -p services/auth test --tests '*VerificationWindowTest'
services/control/gradlew -p services/control test --tests '*LatestRecordCoverageTest'
services/ingestion/gradlew -p services/ingestion test --tests '*WriteModeTest'
services/data/gradlew -p services/data test --tests '*FieldFilterTest'
```

첫 변경은 해당 서비스의 기능 패키지 아래에 둔다. 예를 들어 Control에서 수집 직전 최신값을 조회하는 경우 아래 순서로 연결한다.

| 위치 | 받을 값 | 다음 단계에 넘길 값 |
|---|---|---|
| collection/application/CollectionService | 공유 출처 ID, 이번 회차의 연결들 | 조회 대상인 프로젝트·연결 ID 쌍 |
| collection/infrastructure/LatestRecordsClient | 내부 HTTP 요청 DTO | 출처·프로젝트·연결·버전·최신값, 또는 명시적인 조회 오류 |
| collection/domain/LatestRecordCoverage | 요청한 대상과 반환된 대상 | 일치하면 계속 진행. 누락·중복·다른 출처면 중단 |
| collection/application/CollectionService | 검증된 응답과 승인 규칙 | 현재 버전 재검사 후 작업과 collection.execute 발행 예약 |

첫 테스트에는 성공 응답과 함께 ‘한 연결이 사라진 응답’을 넣는다. 후자는 FULL로 실행하지 않고 전송 예약도 없어야 한다. 반면 대상이 있고 저장 행만 0건이면 해당 대상만 FULL이다. 외부 DTO나 JPA 엔티티를 도메인 규칙에 그대로 넘기지 않는다.

## 개발 순서와 합류 기준

1. [로컬 설정](local-setup.md) 후 각 서비스 README의 테스트부터 실행한다. HTTP는 api → application → domain·infrastructure 순으로 읽고, 큐 입력은 infrastructure에서 역직렬화한 뒤 application으로 넘긴다. 같은 규칙을 여러 곳에서 이미 사용할 때만 shared로 옮긴다.
2. **병렬로 시작한다.** Auth는 가입·세션, Control은 소유자별 프로젝트, Ingestion은 읽기 계약과 저장 가드, Data는 권한 통과 후 조회를 맡는다. 상대 서비스 대신 계약 예시와 테스트 DB로 먼저 확인한다.
3. **첫 합류**는 가입 → 로그인 → 프로젝트 생성 → 초기 분석 → 승인 → 최초 적재 → 웹·외부 조회다. 두 출처 중 한 곳 실패, 응답 유실 후 같은 요청 재전달, 외부 키로 타 프로젝트 조회 거절까지 확인한다.
4. **다음 합류**는 정기·수동 합류, 부분 실패·복구, 출처 변경과 버전 교체, 프로젝트 삭제·탈퇴다. 처리 중 재시작과 지연 결과를 섞고 데이터·문제 상태·재발행 횟수를 확인한다.
5. 서비스의 실제 핸들러와 테스트를 추가할 때 표도 갱신한다. 저장소 루트에서 `python3 docs/contracts/validate.py`를 실행한다([필요 패키지](contracts/README.md)). [통합 검증 목록](contracts/implementation-checklist.md)의 상태 전이·권한·동시성은 별도 실행한다.
