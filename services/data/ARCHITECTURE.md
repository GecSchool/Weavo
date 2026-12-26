# Data 개발 순서

[전체 흐름](../../docs/backend-architecture.md) · [Data HTTP](../../docs/contracts/openapi/data.json) · [내부 호출](../../docs/contracts/openapi/internal.json) · [스펙 2.17](../../docs/spec-decision-log.md) · [Data DB SQL](../ingestion/src/main/resources/db/migration/V1__project_data.sql)

**현재** [DataSecurityTest](src/test/java/com/weavo/data/access/DataSecurityTest.java) → [DataAccessFilter](src/main/java/com/weavo/data/access/DataAccessFilter.java) → [ProjectAccessClient](src/main/java/com/weavo/data/access/ProjectAccessClient.java) 순으로 읽는다. 키 관리는 [KeyController](src/main/java/com/weavo/data/key/api/KeyController.java) → [KeyService](src/main/java/com/weavo/data/key/application/KeyService.java) → [ProjectKeys](src/main/java/com/weavo/data/access/ProjectKeys.java) 순으로 읽는다. 레코드 목록·단건 조회는 [RecordController](src/main/java/com/weavo/data/record/api/RecordController.java) → [RecordService](src/main/java/com/weavo/data/record/application/RecordService.java) → [RecordQuery](src/main/java/com/weavo/data/record/infrastructure/RecordQuery.java) 순으로 읽는다.

## 목표 클래스와 HTTP 진입점

```mermaid
classDiagram
    direction LR
    KeyService : +issue(projectId, name)
    RecordService : +list(query)
    RecordService : +find(query)
    FieldFilter : +supports(fieldType, operator)
    DataAccessFilter --> ProjectKeys
    DataAccessFilter --> KeyUsage
    DataAccessFilter --> ProjectAccessClient
    KeyController --> KeyService
    KeyService --> ProjectKeys
    KeyService --> KeyUsage
    RecordController --> RecordService
    RecordService --> SourceMappingClient
    RecordService --> RecordQuery
    RecordService --> FieldFilter
    RecordService --> CursorCodec
```

| 메서드와 경로 | 책임 위치 | 상태 | 입력 → 결과 |
|---|---|---|---|
| `GET /api/projects/{p}/keys` | `KeyService.list` | 연결 | 소유자 JWT → 키 ID·이름·nullable last_used_at (비밀값 제외) |
| `POST /api/projects/{p}/keys` | `KeyService.issue` | 연결 | 소유자 JWT·키 이름 → 201 발급 시 원문 한 번 |
| `DELETE /api/projects/{p}/keys/{k}` | `KeyService.revoke` | 연결 | 소유자 JWT·키 ID → 폐기 204 |
| `GET /api/projects/{p}/v{v}/records` | `RecordService.list` | 연결 | JWT 또는 X-API-Key·버전·조건 → data와 meta |
| `GET /api/projects/{p}/v{v}/records/{r}` | `RecordService.find` | 연결 | 같은 권한·버전·레코드 ID·fields → 단건 또는 404 |

## 구현과 테스트 순서

1. **access**는 기존 필터를 그대로 통과한다. JWT는 공개키로 검증한다. 외부 원문 키는 [ProjectKeys](src/main/java/com/weavo/data/access/ProjectKeys.java)에서 프로젝트·해시·폐기 여부를 확인하고 [KeyUsage](src/main/java/com/weavo/data/access/KeyUsage.java)가 키당 60초에 60회를 제한한다. Control에 사용자 또는 키 ID와 READ·MANAGE 범위를 전달한다. 사용자 토큰이나 키 원문을 전달하지 않는다. 소유권·계정 상태를 확인할 수 없으면 허용하지 않는다.
2. **key**의 KeyService는 관리 권한이 있는 소유자만 발급·조회·폐기하게 한다. 원문은 발급 응답에만 두고 api_key에는 기존 조회와 같은 해시를 쓴다. Redis의 마지막 사용 시각은 최대값으로 기록하고 사용 이력이 없거나 조회에 실패하면 last_used_at=null을 반환한다. 원문을 복원해 보여줄 수 없으므로 목록 DTO는 [계약의 응답 필드](../../docs/contracts/openapi/data.json)로 제한한다. 발급은 project_data_state 행을 만들거나 잠근 뒤 같은 트랜잭션에서 저장하며, 삭제된 프로젝트는 409로 거절한다. 폐기는 다른 프로젝트의 키와 없는 키에 404를, 이미 폐기한 키에는 204를 반환한다. 발급·폐기는 프로젝트와 키 ID만 감사 로그로 남긴다.
3. **record**는 단건부터 시작한다. RecordQuery는 같은 일관된 읽기 시점의 project_data_state·project_schema·schema_field와 공개 record를 사용한다. project_id와 활성 schema_version을 제한하고 prepare_job_id가 있는 행을 제외한다. 종료 버전은 레코드나 fields 확인보다 먼저 410으로 알리고 latest_version과 latest_path를 함께 반환한다. 공개 전·삭제된 프로젝트와 아직 없는 버전은 404다. field_id로 저장한 값을 api_name으로 돌려주고 fields로 줄여도 필수 시스템 식별자를 유지한다.
4. **출처**는 Control 소유다. SourceMappingClient는 출력에 필요한 project_source_id를 resolve로 묶어 조회한다. source_id 필터·정렬이 있으면 프로젝트의 source-mappings와 revision을 사용한다. 매핑을 읽고 DB를 조회한 뒤 응답 직전에 revision을 다시 확인해, 바뀌었으면 409다. 매핑에 없는 출처의 공개 레코드가 있으면 503이다. 활성·승인 적용 중 매핑과 실제 공개 행을 함께 사용하고, 매핑 오류로 행을 조용히 누락하지 않는다.
5. **목록**은 [FieldFilter.supports](src/main/java/com/weavo/data/record/domain/FieldFilter.java)로 사용자 필드 타입과 연산자를 확인한다. [RecordFilter](src/main/java/com/weavo/data/record/domain/RecordFilter.java)가 값을 타입에 맞게 변환하고 RecordQuery가 비교와 실제 null 판정을 처리한다. 시스템 필드는 record_id·collected_at·source_id·source_url을 지원한다. 문자열·URL은 문자 코드 순서로 정렬하고 null은 방향과 무관하게 마지막에 둔다. 공개 버전과 레코드는 REPEATABLE READ 트랜잭션 하나에서 읽고, 끝난 뒤 Control을 호출한다. 필터는 AND, contains는 영문 대소문자를 구분하지 않는다. 필드·정렬·연산자는 허용 목록으로 선택하고 값은 바인딩한다. 잘못된 조건은 400이다.
6. **페이지 이동**은 limit 기본 100, 범위 1~500이다. 기본 record_id 오름차순, 다른 단일 정렬에도 record_id를 동률 기준으로 쓴다. [CursorCodec](src/main/java/com/weavo/data/record/application/CursorCodec.java)은 프로젝트·버전·필터·정렬의 해시, dataset_revision, source_id 조건이 있을 때의 매핑 revision, 마지막 record_id를 HMAC으로 서명한다. 정렬값은 길이 제한이 없어 토큰에 넣지 않고, revision이 같을 때 마지막 레코드에서 다시 읽어 DB 안에서 비교한다. 조건·데이터가 바뀌면 409로 재조회를 요구하고, 형식이나 서명이 틀리면 400이다. meta에는 schema_version·dataset_revision·returned_count·has_more·next_cursor를 반환한다.

**검증 순서**  [연산자 테스트](src/test/java/com/weavo/data/record/domain/FieldFilterTest.java) → 키로 관리 요청·다른 프로젝트 조회 거절 → 실제 DB의 v1 공개와 v2 준비 분리 → 같은 정렬값·실제 null·빈 문자열 → 두 페이지 사이 스키마·데이터·매핑 변경을 확인한다. [실행 순서](README.md)대로 Ingestion이 마이그레이션을 먼저 적용한다. Data는 수집 결과 큐를 소비하지 않는다.

## 흐름 테스트

[담당 시나리오](src/test/resources/acceptance/data.tsv)에서 하나를 골라 [테스트 실행과 연결 방법](../../docs/backend-flow-tests.md)을 따른다.
