# Ingestion 개발 순서

[전체 흐름](../../docs/backend-architecture.md) · [내부 조회](../../docs/contracts/openapi/internal.json) · [큐](../../docs/contracts/asyncapi/ingestion.json) · [Data DB SQL](src/main/resources/db/migration/V1__project_data.sql) · [메시지 8, 10, 16, 18~21절](../../docs/service-message-contracts.md)

**현재** Flyway와 로컬 AWS 연결, [공지 샘플 실습](EXAMPLE.md)이 있다. 실습은 두 필드를 고정한 테스트 코드다. 내부 HTTP 조회 4개와 큐 수신·중복 처리·결과 발행, `schema.prepare`, `ingestion.execute`, `dataset.apply`, `project-data.delete`를 구현했다. 다른 서비스와의 실제 연결은 아직 확인하지 않았다. 파서 코드는 이 프로세스에서 실행하지 않고 `WEAVO_PARSER_URL`·`WEAVO_PARSER_TOKEN`의 격리 파서에 보낸다. 둘 중 하나라도 없으면 파서가 필요한 적재만 TECHNICAL_FAILURE로 끝난다.

## 목표 클래스와 내부 HTTP

```mermaid
classDiagram
    direction LR
    SchemaService : +prepare(command)
    IngestionService : +ingest(command)
    DatasetService : +apply(command)
    WriteMode : +requiredChange(hasChangeJobId)
    ReceiptService : +replay(jobId, requestHash)
    CommandListener --> SchemaService
    CommandListener --> IngestionService
    CommandListener --> DatasetService
    CommandListener --> ProjectDataDeletionService
    IngestionService --> SnapshotReader
    IngestionService --> WriteMode
    IngestionService --> RecordWriter
    RecordWriter --> ReceiptService
    SchemaService --> ReceiptService
    DatasetService --> ReceiptService
    ProjectDataDeletionService --> ReceiptService
    ReceiptService --> ResultOutbox
```

| 메서드와 경로 | 책임 위치 | 상태 | 입력 → 결과 |
|---|---|---|---|
| `POST /internal/v1/project-sources/latest-records:query` | `RecordQuery.latest` | 연결 | 공유 출처와 연결 쌍 → 대상별 최신 0~3건·버전 |
| `POST /internal/v1/project-schemas:query` | `SchemaQuery.active` | 연결 | 프로젝트 목록 → 공개 상태와 활성 정의 |
| `POST /internal/source-data/deletion-preview` | `DeletionPreviewQuery.find` | 연결 | 삭제 대상 → 영향 건수와 경고 판단 자료 |
| `GET /internal/v1/projects/{project_id}/schemas/{schema_version}/prepared` | `SchemaQuery.prepared` | 연결 | 승인 상태의 프로젝트·버전 → 준비된 정의 또는 404 |

호출자는 Control이다. `WEAVO_CONTROL_SERVICE_TOKEN`으로 서비스 자격증명을 확인한다. 최신값 대상에 공개 전이거나 삭제 중인 프로젝트가 있으면 409 `PROJECT_NOT_PUBLISHED`를 반환한다. 최신값은 공개 버전·프로젝트·연결별로 prepare_job_id가 없는 레코드를 record_id 내림차순으로 읽는다. 어느 대상이든 조회 실패하면 전체 오류로 반환한다. 정상 0건은 해당 대상의 빈 배열이다. 미공개 프로젝트의 활성 조회는 is_public=false와 null 정의를 반환한다. 준비 정의 조회와 삭제 영향 조회의 장애를 ‘없음’으로 처리하지 않는다.

## 첫 작업부터 적재까지

1. **query**에서 위 조회를 구현한다. 테스트 DB에 공개 v1, 미공개 v2, 연결 두 개를 넣고 최신값 배열과 출처별 영향 범위를 확인한다. 공개 v1을 읽을 때 v2의 준비 행이 섞이면 실패다.
2. **job**의 CommandListener는 명령 종류·형식·작업 기한을 검증하고 각 application 서비스로 넘긴다. 이미 처리한 job_id는 `ingestion_receipt`의 요청 해시와 대조한다. 같으면 원래 `result_outbox` 결과를 재발행하고, 다르면 같은 작업으로 재사용하지 않는다. Analysis·Crawler의 시도 선점 API를 호출하지 않는다.
3. **collection**의 SnapshotReader는 부모 수집 job·채택 attempt와 [manifest](../../docs/s3-storage-contract.md)를 대조한다. 목록의 원래 item_index를 사용한다. source_urls에 연결이 없으면 비참여이고, 연결이 있으나 URL이 null이면 참여다. 상세는 consumers의 연결·필드로 매칭한다. failed_project_source_ids에 포함된 연결은 해당 행을 다시 적재하지 않는다. 다른 대상의 HTML을 대신 사용하지 않는다.
4. FieldExtractor → 필요 시 격리 파서 → 타입 변환을 적용한다. 정기·수동에서 추출과 파싱이 성공한 실제 필수 null은 그 행만 제외한다. 선택자·변환 오류를 정상 null로 바꾸지 않는다. 정상 추출 0건, 정상 추출 후 중복 제외로 신규 0건, 실행기 장애로 미측정인 null을 구분한다. 필요한 실패 근거는 S3 계약 3.3에 따른다.
5. **저장 직전** 프로젝트 상태 행과 해당 가드를 잠그고 중복 작업·삭제·버전·연결 revision을 재확인한다. 추출과 S3 읽기 중에는 쓰기 잠금을 잡지 않는다. RecordWriter는 대상 저장 규칙을 적용하고 업무 변경·receipt·결과 Outbox를 한 트랜잭션에 기록한다. 중간 실패가 부분 공개로 남으면 안 된다. 커밋 뒤 수신을 확정하고 결과 발행 실패만 재시도할 수 있게 한다.

## 승인과 공개의 분기

[WriteMode.requiredChange](src/main/java/com/weavo/ingestion/collection/domain/WriteMode.java)는 ingestion.execute의 모드와 change_job_id 유무에서 **필요한 변경 종류**만 계산한다. 실제 OPEN 상태·같은 변경 ID·대상·버전 검증은 DB 쓰기 시 별도로 한다. 모드 이름만으로 무조건 공개하지 않는다.

| 상황 | Control이 순서대로 요청할 작업 | 쓰기 시 확인할 상태 |
|---|---|---|
| 최초·미공개 v1 최초 재시도 | INITIAL 시작 → schema.prepare → 대상별 APPEND | 승인 정의와 pending revision 일치. 첫 정상 적재부터 공개하고 성공분은 유지. 미공개 상태의 승인 v1 출처 추가도 새 INITIAL로 시작 |
| 일반 반복 | 변경 ID 없는 APPEND | 현재 source_write_guard와 버전 일치. 최신 3건 밖의 중복도 기존 사용자 필드값으로 거르고 뒤에서부터 신규만 저장 |
| 공개 버전에 연결 추가 | SOURCE_CHANGE 시작 → APPROVED_SOURCE_APPEND | 신규 연결별 정상 적재 성공분을 즉시 공개. 실패·정상 0건은 해당 쓰기 롤백 |
| 삭제만 또는 같은 버전의 추가와 삭제 | SOURCE_CHANGE 시작 → 추가분 전부 성공 후 UPDATE_SOURCES | 삭제만이면 추가 대기 없이 진행. prepared_results는 빈 배열. 삭제 연결 차단, 마지막 출처여도 스키마 유지 |
| 필드 구조 변경 | SCHEMA_REVISION 시작 → schema.prepare → 전 대상 PREPARE → REPLACE | 준비 행은 prepare_job_id로 분리. 단 하나라도 실패·0건이면 기존 공개 버전 유지. 모두 성공해야 원자 전환 |
| 표시 정보 또는 커넥터만 변경 | UPDATE_SCHEMA_METADATA 또는 SET_CONNECTOR_REVISION | 구조 변경과 분리. 활성 가드와 승인 준비 중인 pending revision을 구별 |
| 프로젝트 삭제 | project-data.delete | 재생성을 막고 키·데이터를 정리한다. 재처리용 최소 기록을 보존한다 |

변경 시작과 종료는 dataset.apply의 BEGIN_CHANGE·END_CHANGE다. 각각 독립 자식 job_id를 쓰고 같은 change_job_id를 공유한다. `project_data_state`와 `change_guard`를 직렬화한다. OPEN 동안 재시도할 수 있고 CLOSED는 다시 열지 않는다. 종료는 완료 또는 포기 결정 후 실제 적용분까지 반환한다. REPLACE 응답이 유실되면 원래 작업을 재전달해 결과부터 확인한다. 이미 적용된 교체를 임의로 되돌리지 않는다.

**저장 주체**  SchemaService는 project_schema·schema_field, RecordWriter는 record의 field_id 기반 값, DatasetService와 DatasetWriter는 공개 포인터와 연결별 가드, ProjectDeletionService는 프로젝트 정리를 관리한다. 삭제된 프로젝트의 api_key INSERT는 V2 트리거가 거절한다(SQLSTATE 23503). V1 수정 대신 후속 Flyway 버전을 사용한다.

**검증 순서**  [모드 테스트](src/test/java/com/weavo/ingestion/collection/domain/WriteModeTest.java) → [고정 샘플](src/test/java/com/weavo/ingestion/example/NoticeSnapshotExampleTest.java) → 계정·출처가 다른 manifest 거절 → 실제 PostgreSQL 동시 재전달·실패 롤백 → 종료와 늦은 준비 쓰기 경합 → 결과 발행 재시도 후 같은 event_id를 확인한다.

## 흐름 테스트

[담당 시나리오](src/test/resources/acceptance/ingestion.tsv)에서 하나를 골라 [테스트 실행과 연결 방법](../../docs/backend-flow-tests.md)을 따른다.
