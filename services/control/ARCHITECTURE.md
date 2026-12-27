# Control 개발 순서

[전체 흐름](../../docs/backend-architecture.md) · [HTTP](../../docs/contracts/openapi/control.json) · [내부 호출](../../docs/contracts/openapi/internal.json) · [큐](../../docs/contracts/asyncapi/control.json) · [프로젝트·작업 SQL](src/main/resources/db/migration/V1__projects_and_jobs.sql)

**현재** [ProjectLookupTest](src/test/java/com/weavo/control/project/ProjectLookupTest.java)에서 시작한다. [ProjectController.find](src/main/java/com/weavo/control/project/api/ProjectController.java) → [ProjectService.find](src/main/java/com/weavo/control/project/application/ProjectService.java) → ProjectRepository·ProjectSourceQuery 순으로 읽는다. JWT를 검증한 뒤 AccountStatusFilter가 계정 상태를 확인한다. Redis 상태를 신뢰할 수 없으면 Auth 원본을 확인하고, 확인할 수 없으면 503으로 닫는다. Data의 내부 요청은 [ProjectAccess.check](src/main/java/com/weavo/control/project/application/ProjectAccess.java)에서 별도로 검사한다. 프로젝트 생성은 프로젝트와 URL별 연결을 같은 트랜잭션에서 저장한다. 분석은 별도 요청에서 시작한다.

## 목표 클래스와 HTTP 진입점

**프로젝트 조회와 후보 승인**

```mermaid
classDiagram
    direction LR
    ProjectController --> ProjectService
    ProjectService --> ProjectRepository
    ProjectService --> ProjectSourceQuery
    ProjectAccessController --> ProjectAccess
    ProjectAccess --> AccountAccess
    AnalysisService --> CandidateService
    CandidateService --> SampleReader
    ChangeService --> CandidateService
    ChangeService --> JobService
    ProjectService : +find(projectId, userId)
    CandidateService : +patch(command)
    ChangeService : +approve(command)
```

**공유 수집과 복구**  두 그림의 JobService는 같은 작업 원장을 사용한다.

```mermaid
classDiagram
    direction LR
    ScheduleService --> CollectionService
    CollectionService --> LatestRecordCoverage
    CollectionService --> JobService
    RecoveryService --> JobService
    RecoveryService --> IssueService
    JobService --> OutboxRepository
    JobService : +claim(command)
    CollectionService : +accept(result)
    LatestRecordCoverage : +verify(sourceId, requested, returnedSourceId, returned)
```

| 메서드와 경로 | 책임 위치 | 상태 | 입력 → 결과 |
|---|---|---|---|
| `GET /control/v1/projects` | `ProjectController.list` | 연결 | 소유자 → 상태와 진행 중 분석·작업 ID |
| `POST /control/v1/projects` | `ProjectCreationController.create` | 연결 | 키·이름·목적·URL 목록·이메일 설정 → 201 project_id |
| `GET /control/v1/projects/{p}` | `ProjectController.find` | 연결 | 소유자·프로젝트 → 설정과 출처별 상태 |
| `PATCH /control/v1/projects/{p}` | `ProjectController.update` | 연결 | 이름·알림만 변경 |
| `DELETE /control/v1/projects/{p}` | `ProjectDeletionController.delete` | 연결 | confirm=true → 202 정리 job_id |
| `GET /control/v1/projects/{p}/sources` | `ProjectController.sources` | 연결 | 프로젝트 → 연결별 ID·URL·진행 상태 |
| `POST /control/v1/projects/{p}/sources` | `SourceChangeController.addSource` | 연결 | 분석 ID·예상 revision·URL → 201 새 연결·revision·작업 |
| `DELETE /control/v1/projects/{p}/sources/{s}` | `SourceChangeController.removeSource` | 연결 | 분석 ID·예상 revision → 삭제 후보와 새 revision |
| `POST /control/v1/projects/{p}/analyses` | `AnalysisController.start` | 연결 | initial·연결 목록 → 202 분석과 작업 ID (initial·schema_revision·source_attachment) |
| `GET /control/v1/projects/{p}/analyses/{a}` | `AnalysisCandidateController.find` | 연결 | 분석 ID → 진행률·후보·검증·샘플·삭제 영향 |
| `POST /control/v1/projects/{p}/analyses/{a}/sources/{s}/retry` | `CandidateEditing.retry` | 연결 | 분석·연결 → 202 해당 출처 작업 ID |
| `PATCH /control/v1/projects/{p}/analyses/{a}/candidate` | `CandidateEditing.patch` | 연결 | 예상 revision·부분 수정 → 승계 200 또는 재검증 202 |
| `POST /control/v1/projects/{p}/analyses/{a}/approve` | `CandidateApproval.approve` | 연결 | candidate_revision → 202 적용 작업 |
| `POST /control/v1/projects/{p}/sources/{s}/recheck` | `RecoveryService.recheck` | 예정 | 열린 0건 문제 → 202 분석·작업 ID |
| `GET /control/v1/projects/{p}/schema` | `SourceChangeController.schema` | 연결 | 프로젝트 → 활성 스키마·API 버전 |
| `POST /control/v1/projects/{p}/analyses/{a}/cancel` | `CandidateEditing.cancel` | 연결 | 예상 revision → 승인 전 취소 204 |
| `POST /control/v1/projects/{p}/collect` | `ManualCollectionController.collect` | 연결 | 프로젝트 전체 → 대표 작업 또는 409 |
| `POST /control/v1/projects/{p}/sources/{s}/collect` | `ManualCollectionController.collect` | 연결 | 연결 하나 → 수동 요청 작업 |
| `GET /control/v1/projects/{p}/jobs` | `JobController.list` | 연결 | 소유 프로젝트의 최근 작업 또는 선택 출처의 실제 수집 회차 최대 5건 |
| `GET /control/v1/jobs/{j}` | `JobController.find` | 연결 | 작업 ID·필수 project_id → 해당 프로젝트의 참여 결과 |
| `GET /internal/v1/projects/{p}/access` | `ProjectAccessController.check` | 연결 | Data의 주체·범위 → 접근 결정 |
| `POST /internal/v1/project-sources:resolve` | `SourceMappingController.resolve` | 연결 | Data의 연결 목록 → 출처 ID 대응 |
| `POST /internal/v1/jobs/{job_id}/attempts:claim` | `WorkerAttemptController.claim` | 연결 | Analysis·Crawler → 실행 가능한 시도 선점 판정 |
| `POST /internal/v1/jobs/{job_id}/attempts/{attempt_id}:heartbeat` | `WorkerAttemptController.heartbeat` | 연결 | 활성 시도만 임대 갱신 |
| `POST /internal/v1/account-deletions` | `ProjectDeletionController.withdraw` | 연결 | Auth의 소유자 → 중복 접수에도 같은 정리 작업 |
| `GET /internal/v1/projects/{project_id}/source-mappings` | `SourceMappingController.mappings` | 연결 | Data의 프로젝트 → 공개 대상 연결 매핑과 revision |

- 프로젝트 삭제와 회원 탈퇴는 데이터 삭제 결과를 받은 뒤 소유 프로젝트 설정을 정리한다. Auth 완료 통지는 HTTP 204를 확인할 때까지 같은 정리 ID로 재전송한다.
- S3 정리 작업은 `WEAVO_S3_REDRIVE_RETENTION_SECONDS`에 설정한 큐·DLQ 재처리 기간이 지난 뒤 처리한다. 값이 0이면 정리 작업을 보관한다. 공유 스냅샷은 남은 참가자의 참조를 불변 정리본에 유지한다.

## 구현 단위와 완료 조건

### 1. project · source

- 인증 주체에서 owner_id를 얻는다. 생성할 때 소유자와 Idempotency-Key, 본문 해시를 잠그거나 유일 제약으로 직렬화한다. `project_creation`, `project`, URL별 `project_source`를 함께 커밋한다. 최소 24시간 같은 요청은 같은 ID, 다른 본문은 409다. 생성 직후 분석을 자동 발행하지 않는다.
- `project_source_id`는 프로젝트의 연결이고 `source_id`는 공유 목록이다. 분석 전에는 후자가 없을 수 있다. 목록 URL과 목록 이동 규칙이 일치해야 `shared_source`를 공유한다. 상세 이동·선택자·파싱은 `field_connector`에 둔다. 추가·삭제는 승인 전 후보에만 반영한다.
- 내부 읽기는 호출 서비스 신원과 프로젝트 범위를 검사한다. 출처 매핑에 활성 연결과 승인된 APPLYING 연결은 포함하고 미승인 후보·삭제 연결은 제외한다. 실제 레코드 공개는 Data가 결정한다.

### 2. job · analysis

- `job`과 `outbox`에 작업과 명령을 같이 저장한다. 발행기는 커밋 후 재시도한다. Analysis·Crawler만 선점·갱신한다. 임대 만료 시 미완료 작업은 같은 job_id로 재전달하고 이전 attempt 결과는 거절한다. Ingestion 쓰기는 별도의 receipt 계약을 쓴다.
- AnalysisService.start는 최초 중복 요청의 대상 일치 여부를 검사한다. accept는 요청과 현재 `analysis` 상태를 대조하고 S3 중간 결과와 샘플 본문을 확인한다. 채택 시 추천 근거·표본 수·필드 순서를 저장하고 `source_validation`에 실제 샘플 revision과 참조를 남긴다. 사용자에게는 샘플값만 반환한다.
- CandidateService.patch는 field_id·연결별로 병합한다. 생략은 보존, 제외 목록은 전체 교체, 이동 규칙은 출처별 교체다. 표시만 바뀌면 검증 승계 사유를 남기고, 추출이 바뀌면 영향 출처만 REVALIDATE한다. 같은 연결의 진행 중 retry는 같은 작업을 반환한다. 취소·승인 뒤 늦은 결과는 채택하지 않는다.
- ChangeService.approve는 잠금 아래 현재 revision·검증·필수 매핑·삭제 영향·이전 변경 종료를 확인한다. revision 충돌은 409, 검증 미충족은 422다. 삭제 영향 조회 장애는 0건이 아니다. 버전을 바꾸는 동안 일반 쓰기 발행을 보류하고 기존 쓰기 종료를 기다린다. Data의 실제 전환 확인과 Control의 커넥터 활성화가 끝나야 재개한다. 구조·출처·표시·커넥터 변경별 쓰기 순서는 [Ingestion 변경 표](../ingestion/ARCHITECTURE.md)를 따른다.

### 3. collection · schedule

- `RevisionStart`는 승인한 전체 출처와 `SCHEMA_REVISION` 변경의 OPEN 및 스키마 준비 응답을 대조한다. `RevisionCollections`는 활성 커넥터를 보존하고 승인한 후보로 출처별 FULL을 예약한다. 수동 요청과 정기 슬롯은 이 수집에 합류하지 않는다.
- `RevisionWrites`는 승인된 버전으로 수행한 PREPARE의 결과를 채택한다. `RevisionFinish`는 부모 변경을 잠그고 모든 연결의 준비 결과를 집계한다. 전원 성공은 전환 대기, 실패·0건은 변경 포기다. 종료 확인 전까지 미종료 승인 변경을 유지한다.
- `RevisionSwitch`가 모든 연결의 승인 버전·적재 작업·정상 건수를 다시 대조하고 프로젝트의 기존 쓰기가 끝나면 `READY`에서 `REPLACING`으로 전환한다. `RevisionResults`는 공개된 프로젝트·버전·활성 연결을 대조하고 커넥터 이력을 보존하면서 새 규칙과 종료 명령을 한 트랜잭션에 저장한다.
- `ENDING`에서 적용 여부가 일치하는 종료 결과를 받으면 `CLOSED`로 기록하고 변경 잠금을 해제한다. `ALREADY_APPLIED`는 원래 교체 작업 ID를 대조하고, 그 결과가 아직 없을 때 원본 Outbox를 재전달한다. 확인한 교체와 종료 명령은 중복 생성하지 않는다.

- [AppendResults](src/main/java/com/weavo/control/collection/application/AppendResults.java)는 APPEND 자식의 응답과 수집 작업을 대조하고, [CollectionSummary](src/main/java/com/weavo/control/collection/application/CollectionSummary.java)가 수집·적재 결과를 연결별로 집계한다. 최초 변경 행을 잠근 뒤 종료 가능 여부와 중복 요청을 검사한다. [InitialEndResults](src/main/java/com/weavo/control/collection/application/InitialEndResults.java)는 CLOSED 응답의 실제 커밋 목록과 승인 대상의 성공한 적재 작업을 대조한다. 프로젝트·출처 상태 반영과 승인 잠금 해제는 한 트랜잭션에서 처리한다.

- [CollectionCompletion](src/main/java/com/weavo/control/collection/domain/CollectionCompletion.java)은 Crawler 결과의 형식과 수집 작업·시도별 manifest 경로를 검증한다. [CollectionResults](src/main/java/com/weavo/control/collection/application/CollectionResults.java)는 원본 명령과 현재 매핑을 대조하고 DB 잠금을 획득한 후에도 임대와 실행 기한이 유효한 경우에만 결과를 채택한다. 결과와 연결별 집계, 스냅샷 및 [IngestionCommands](src/main/java/com/weavo/control/collection/application/IngestionCommands.java)의 적재 요청은 함께 커밋한다. `job_project_result.ingestion_job_id`로 적재가 필요한 연결을 식별한다.

- [InitialChangeResults](src/main/java/com/weavo/control/collection/application/InitialChangeResults.java)는 기존 결과 리스너에서 최초 승인 변경만 처리한다. Ingestion 결과의 `job_id`를 원래 발행 명령과 연결하고 진행 중인 프로젝트·변경과 승인 버전을 대조한다. OPEN 성공에만 스키마를 준비하고, 해당 준비의 성공에만 [InitialCollections](src/main/java/com/weavo/control/collection/application/InitialCollections.java)를 호출한다.
- 최초 `schema.prepare` 재전달 시 발행기는 짧은 트랜잭션으로 현재 OPEN 변경과 발행 예약을 확인한다. 트랜잭션 밖에서 승인 v1의 프로젝트·버전·필드를 대조하고 다시 예약을 확인한다. 조회 중 결과가 확정됐거나 예약이 교체됐으면 재발행하지 않는다. 조회 결과만으로는 변경을 확정할 수 없어 유효한 대기 작업은 동일한 원본 명령으로 Ingestion의 처리 결과를 요청한다.
- 원래 명령의 대상·커넥터와 현재 연결을 대조한 뒤 공유 출처 순서로 잠근다. 같은 출처의 수집·적재가 진행 중이면 결과 채택을 롤백하고 재전달을 기다린다. 최초 요청은 승인 정의와 빈 최신값 배열을 사용한다. 결과 수신, 자식 작업 종료, 다음 명령 저장을 함께 커밋한다.

- [SourceSchedules](src/main/java/com/weavo/control/collection/application/SourceSchedules.java)는 활성 연결과 일정 등록 원장을 비교한다. 출처별로 미래 시작 시각을 분산하고 짧은 임대 기간을 기록한 뒤 DB 트랜잭션 밖에서 Scheduler를 호출한다. [SourceScheduler](src/main/java/com/weavo/control/collection/infrastructure/SourceScheduler.java)는 고정 이름으로 등록·조회하며, 응답을 잃으면 실제 설정을 대조한다. 마지막 연결을 해제하면 원격 일정 삭제를 확인한 뒤 원장을 정리한다.
- 출처별 12시간 일정과 즉시 최초 작업을 분리한다. [ScheduleSignalListener](src/main/java/com/weavo/control/collection/infrastructure/ScheduleSignalListener.java)는 정기 요청 큐를 소비하고 [CollectionSlots](src/main/java/com/weavo/control/collection/application/CollectionSlots.java)가 같은 공유 출처·예정 시각을 한 번 기록한 뒤에만 메시지를 삭제한다. 비활성 출처의 신호는 무시한 기록을 남긴다.
- 기존 실행이 모든 활성 연결을 포함하면 해당 작업을 재사용한다. 미참여 대상이 있으면 이전 수집·적재가 끝날 때까지 대기한다. 예약과 수동 요청이 함께 대기하면 우선 큐로 한 번 발행한다. 실행 작업, 발행 대기 기록과 정기 예약의 연결은 함께 커밋한다.
- 수집 직전 Ingestion의 최신값 응답을 [LatestRecordCoverage.verify](src/main/java/com/weavo/control/collection/domain/LatestRecordCoverage.java)로 대조한다. 대상별 배열이 비면 FULL, 대상 자체가 빠지면 요청 전체를 보류한다. 이 규칙은 **대상 집합만** 검사한다. 최신 0~3건의 형식·활성 버전·커넥터와 연결 소유는 호출부가 다시 검사한다.
- 최초 FULL은 최대 600초, 정기는 300초, 그 외 FULL 포함은 300초, 나머지 순수 증분은 60초다. 리비전은 전부 FULL이다. Crawler가 항목 순서로 최신값을 일대일 비교한다. 3건 중 2건 일치 시 한 구간 더, 기준 1~2건은 모두 확인한 구간에서 끝낸다. 모든 참여자의 종료 여부를 확인한다.
- 수동 요청마다 대표 job을 만들고 `job_execution_link`로 실제 수집·연결에 합류한다. 참여하지 않은 대상은 다음 회차로 넘긴다. `job_project_result`에 대상별 건수·오류를 기록한다. snapshot_ref와 대상별 can_ingest를 확인하고 같은 수집·연결에 적재 자식은 한 번만 생성한다. 새 후보가 있는 NO_CHANGE도 포함한다. 필요한 모든 적재가 끝나야 집계하고 같은 출처의 다음 작업을 연다.
- [ManualRequests](src/main/java/com/weavo/control/collection/application/ManualRequests.java)는 요청 시 대상별 대기 행을 먼저 기록한다. [ManualExecution](src/main/java/com/weavo/control/collection/application/ManualExecution.java)은 진행 중인 실행과 대상이 같으면 연결하고, 요청 범위 안의 수집·적재 결과만 집계한다. 별도 워커는 남은 대기 행을 재조회하므로 프로세스가 재시작되어도 예약이 유지된다.
- [ManualDispatch](src/main/java/com/weavo/control/collection/application/ManualDispatch.java)는 공유 출처 잠금을 풀고 Ingestion에서 공개 스키마와 최신값을 조회한다. 잠금을 다시 얻어 활성 대상, 커넥터와 탐색 규칙을 재확인하고 실제 수집과 대상별 원장, 우선 큐 발행 대기를 같은 트랜잭션에 저장한다.
- 작업 목록은 프로젝트 최근 작업과 출처별 실제 수집 회차를 구분한다. 적재 자식을 새 수집으로 세지 않는다. 열린 `source_issue`는 최근 5회 밖에 있어도 조회한다.
- [JobQueryService](src/main/java/com/weavo/control/job/application/JobQueryService.java)는 같은 읽기 트랜잭션에서 소유권과 삭제 상태를 확인한다. [JobQuery](src/main/java/com/weavo/control/job/infrastructure/JobQuery.java)는 공유 수집에 참여한 연결과 대표 요청의 실행 링크를 구분한다. 적재 대기 중에는 연결 결과를 진행 중으로 표시하고 정상 추출 건수를 비워 둔다. 최초 변경은 정상 APPEND 수신이 확인된 시점부터 공개 버전 1을 표시한다.

### 4. recovery · deletion

- 이미 공개된 연결은 `RecheckResults`가 검증 결과를 채택하는 트랜잭션에서 기존 반복 수집 요청을 예약한다. `MANUAL` 작업의 부모는 재확인 분석 작업이다. `ManualExecution`은 이 요청을 새로 시작하는 실행에만 연결한다. 출처 조회와 중복 접수는 해당 작업 종료까지 같은 접수 ID를 반환한다.

- `RecheckResults`는 외부 샘플과 공개 정의를 조회한 후 트랜잭션에서 임대·문제·승인 대상을 다시 확인한다. 미공개 연결의 재개는 재확인 분석 ID에 새 변경을 연결하고, 이전 승인과 처리 이력은 유지한다.
- `RecheckChange`는 재확인 작업, 승인된 한 연결, 원래 BEGIN 명령과 OPEN 결과를 대조한다. 공개된 v1에 추가하는 경우 기존 공개 리비전이 있으므로 추가 커밋이 없는 종료에서도 공개 상태를 유지한다.

- `RecheckRequests`는 프로젝트 행을 잠그고 0건 문제와 기존 승인 정의를 연결한다. V10 `source_recheck`는 재확인 작업별 문제·승인 변경·공유 출처·탐색 버전을 기록한다. 기존 프로젝트의 현재 변경과 분석 ID는 유지한다.
- 같은 출처의 대기 요청은 발행 기한과 Outbox가 없는 분석 작업으로 조회된다. `InitialEndResults`가 기존 변경의 종료를 확인한 트랜잭션에서 대기를 해제하며, 승인 규칙과 문제를 다시 대조해 같은 작업에 `RECHECK_SOURCE`를 발행하거나 취소한다. 기한은 발행 준비 시점부터 계산한다.

- `CollectionResults`가 현재 시도의 실패를 채택한 트랜잭션에서 `CollectionRetries`가 재수집 자격을 판정한다. 최초 작업에 한해 남은 실행 시간과 DB 기한 중 짧은 쪽의 정수 초를 사용한다. V9 `collection_retry`가 원본과 후속 작업을 일대일로 연결한다. 대상, 규칙, 실행 사유를 유지하고 후속 결과 전에는 부모 작업을 닫지 않는다.
- 발행 결과가 미확정인 적재는 기존 Outbox 재전달 절차를 따른다. 확정 실패가 기록된 적재를 다시 수행하려면 Ingestion의 처리 이력과 별개의 명시적 요청이 필요하다.

- `IssueObservations`는 Crawler의 유효 시도·임대와 Ingestion의 진행 중인 적재를 각각 원본 명령에 대조한다. 중간 이벤트는 작업을 끝내지 않는다. `SourceIssues`는 관찰과 완료가 같은 문제를 한 번만 열도록 하고, 0건이면 알림 설정에 따라 V8 발송 대기를 같은 트랜잭션에 저장한다. 이후 회차에 목록이 확인되거나 정상 추출이 확인되면 해당 0건 문제를 해제한다.
- `RepairEvidence`는 탐색·추출·파싱·변환 오류에 한해 수집 회차와 실제 오류 발생 작업, 범위, 허용한 단계 및 명령의 스키마로 확인된 필드 ID를 `source_issue.evidence`에 보존한다. 같은 회차에서는 명시적인 문제 통지를 우선한다. 완료 결과만 받은 경우 필드가 지정된 상세 이동 실패는 해당 연결에 한정한다. 오류 원문과 S3 참조는 이 근거에 복사하지 않는다.
- `PendingRepairInputs`는 OPEN 변경의 현재 수집 작업과 승인 샘플을 대조해 복구 요청을 만든다. 분석 결과 수신 시 같은 기준을 다시 확인한다. `ConnectorSync`는 ACTIVE와 CHANGE의 결과를 분리한다. `ChangeRecovery`가 동기화 성공을 확인한 뒤 `pending_connector`에 변경별 규칙을 기록하고 `job_execution_link`를 새 FULL 작업으로 옮긴다. 승인 원본과 BEGIN 명령은 유지한다. 리비전 준비와 교체는 새 버전의 PREPARE만 사용한다.
- `RepairRequests`는 공유 출처 잠금 안에서 작업과 참여 대상을 정한 뒤 트랜잭션 밖에서 Ingestion을 조회한다. 발행 직전에 다시 잠그고 오류·대상·버전과 수집 및 적재 종료를 대조한다. `ActiveConnectors`가 일반 수집과 복구에 같은 필드 규칙을 제공한다.
- V11 `source_repair`는 수집과 오류 발생 작업, 출처, 탐색 버전, 분석 작업을 연결한다. 같은 회차의 공유 오류는 출처별로 한 건, 개별 오류는 연결별로 한 건만 기록한다. 기준 부족은 `NEEDS_REVIEW`, 발행은 `ANALYZING`으로 기록한다. 조회 실패는 재시도할 수 있도록 기록을 확정하지 않는다.
- `RepairResults`는 결과의 요청·시도·임대와 분석 대상을 대조하고 트랜잭션 밖에서 `RepairValidation`으로 샘플을 검증한다. 저장 직전에 기한과 대상 버전을 다시 확인한다. 중복 결과와 이전 시도의 결과는 반영하지 않는다.
- 검증을 마친 후보는 `VERIFIED`, 개별 커넥터의 스키마 변경은 `APPROVAL_REQUIRED`, 공유 실패 중 프로젝트별 검토 근거가 확인된 경우는 `PROJECT_REVIEW`로 기록한다. 분석 결과만으로 활성 버전을 바꾸거나 출처 문제를 해제하지 않는다.
- `RepairActivation`은 최신값 조회 전후에 승인 변경·검증 범위·활성 버전을 다시 대조한다. 공유 탐색 갱신과 우선순위 `RECOVERY` 등록은 같은 트랜잭션으로 처리한다. 개별 커넥터는 `ConnectorSync`가 `SET_CONNECTOR_REVISION`을 ACTIVE 범위로 보내며 기존 Outbox가 같은 작업을 재발행한다. 성공을 확인할 때까지 해당 연결의 새 발행을 보류한다.
- V12는 `source_repair`에 버전 동기화와 재수집 작업 ID를 기록한다. `SYNCING`에서 성공 응답과 일치하면 `SYNCED`가 된다. `COLLECTING`에서는 일시 오류 재시도 시 재수집 작업 ID를 갱신한다. `CollectionSummary`가 모든 참여자의 정상 추출과 필요한 APPEND를 확인하고 같은 오류만 해결한다. 0건이나 일부 실패는 확인 대상으로 유지한다.
- `IssueNotifications`는 해결 여부·연결·프로젝트 설정을 확인해 발송 대상을 확보하고 트랜잭션 밖에서 발송한다. 실패한 발송만 제한 횟수 내에서 다시 시도한다. 공급자 응답이 유실되면 중복 가능성이 있으므로 같은 문제 ID를 전달한다.

- `received_event`의 중복 제거와 현재 작업·대상·시도 검사를 함께 한다. JobService는 DLQ와 기한 초과도 확인해 최종 상태를 기록한다. 수신 기록과 시도별 result.json은 재전달·DLQ 재처리 가능 기간까지 보존한다. S3 정리 시 실제 실행 종료와 참조를 확인하고 새 참조 등록과 삭제 확정을 직렬화한다. 문제 관찰과 최종 결과가 같은 문제를 두 번 열거나 메일을 중복 발송하지 않게 한다. 발송 실패는 수집 결과를 되돌리지 않는다. 차단은 우회하지 않고, 파서 실행기 장애는 기술 재시도, 잘못된 규칙은 복구로 보낸다.
- 공유 이동 실패는 출처 단위, 필드 실패는 해당 연결 단위다. 기존 적재가 끝난 후 DB 최신 최대 3건을 **모두** 대조한다. 0건이면 승인 샘플을 사용한다. 기준이 없거나 검증에 실패하면 자동 적용하지 않는다. 복구 검증은 최초 포함 최대 3회다. 공유 규칙은 모든 영향 프로젝트가 통과해야 바꾼다. 하나라도 스키마 변경이 필요하면 공유 적용을 보류하고 PROJECT_SCHEMA_REVIEW_REQUIRED가 표시된 프로젝트만 별도 분석·승인을 거친다. 복구 성공도 필요한 재수집·적재까지 확인한다.
- 목록 또는 정상 추출 0건이면 문제 표시와 설정된 이메일 알림을 먼저 처리한다. 자동 복구 중에는 OPEN을 유지한다. 사용자 조치가 필요해지면 진행분을 확인해 END_CHANGE(ABANDONED)를 요청한다. 응답 유실·ALREADY_APPLIED는 실제 적용 결과를 재확인한다. 재확인은 접수할 수 있지만 이전 변경 종료 확인까지 실행과 새 승인을 보류한다.
- 재확인이 통과하면 신규 변경 ID를 쓴다. 미공개 v1은 INITIAL, 공개 v1의 실패한 최초 연결은 SOURCE_CHANGE와 APPROVED_SOURCE_APPEND, 중단된 버전 교체는 여전히 유효한 승인 정의로 SCHEMA_REVISION 전체를 다시 준비한다. 기존 연결의 단순 규칙 복구는 일반 재수집으로 돌아간다([명세 10.7](../../docs/service-message-contracts.md)).
- 프로젝트 삭제는 접근·새 작업 차단 → 데이터 삭제 결과 확인 → 공유 객체의 잔여 참여자 보존과 일정 정리 → 작업 종결까지 추적한다. 삭제 중·실패 상태는 최소 정보만 보인다. 탈퇴는 소유 프로젝트 정리 후 Auth에 완료를 통지하고 응답이 유실되면 다시 통지한다.

**저장 설계 확인**  V1의 작업·Outbox 필드만으로 일정 슬롯 중복 방지, 동일 회차·연결의 적재 단일 생성, 승인 변경과 종료 통지 재처리가 자동 보장되지는 않는다. 각 기능 PR에서 재시작 후 복원할 키·원본·상태와 유일 제약 또는 잠금 방식을 정한다. 원본 명령을 재사용한다면 재전달 기간 동안 보존한다. 추가 열이나 제약은 새 Flyway 버전에 둔다.

**검증 순서**  [대상 대조 테스트](src/test/java/com/weavo/control/collection/domain/LatestRecordCoverageTest.java) → 동일 키 동시 생성 → 후보 편집 도중 이전 결과 도착 → 같은 회차의 두 프로젝트 중 하나만 적재 → 같은 event_id 재전달과 임대 만료 → 삭제 도중 지연 쓰기를 확인한다. [메시지 10.5~10.8, 19~23절](../../docs/service-message-contracts.md)을 함께 본다.

## 흐름 테스트

[담당 시나리오](src/test/resources/acceptance/control.tsv)에서 하나를 골라 [테스트 실행과 연결 방법](../../docs/backend-flow-tests.md)을 따른다.

- `RevisionCandidates`는 Ingestion에서 공개 스키마를 조회하고 Control의 활성 연결·커넥터와 함께 `revision_candidate_baseline`에 보관한다. `CandidateApproval`은 승인 시 기준 상태와 현재 상태를 대조하고 승인 스냅샷과 Outbox를 함께 기록한다. `RevisionStart`가 OPEN 결과를 확인한 뒤 스키마 준비를 요청한다.
