# 백엔드 흐름 테스트 시작하기

담당 서비스에서 **한 시나리오를 골라 실패를 확인하고, 실제 기능을 구현한 뒤 같은 테스트를 다시 실행**한다. Java 21과 [로컬 개발 환경](local-setup.md)을 준비한다. 아래 명령은 저장소 루트 기준이다.

## 1. 먼저 실행해 보기

```sh
cd services/control
./gradlew acceptanceReport
./gradlew acceptanceTest -Pscenario=control-latest-missing
./gradlew test
```

- `acceptanceReport`는 연결한 테스트를 실행하고 미연결은 건너뜀으로 남긴다. `build/reports/tests/acceptanceReport/index.html`에서 시나리오 이름과 결과를 확인한다. 건너뜀은 이 목록의 어댑터가 없다는 뜻이다. 기존 개별 테스트나 운영 코드가 존재할 수도 있다.
- `acceptanceTest`는 지정한 항목의 어댑터가 없으면 실패한다. ID를 빼면 해당 서비스의 모든 항목을 요구한다. 보고서에서 아직 연결하지 않은 항목을 찾은 뒤 하나씩 지정하는 편이 좋다.
- `test`는 연결한 시나리오와 기존 테스트를 실행한다. CI는 이 작업과 공통 테스트, 문서 계약 검사를 실행한다. 전체 인수 검사는 개발 중 기본 CI에서 제외한다.

| 시나리오 목록 | 실행 코드 | 연결된 예시 ID |
|---|---|---|
| [auth](../services/auth/src/test/resources/acceptance/auth.tsv) | [AuthFlowTest.java](../services/auth/src/test/java/com/weavo/auth/verification/domain/AuthFlowTest.java) | `auth-expired` |
| [control](../services/control/src/test/resources/acceptance/control.tsv) | [ControlFlowTest.java](../services/control/src/test/java/com/weavo/control/access/ControlFlowTest.java) | `control-latest-missing` |
| [data](../services/data/src/test/resources/acceptance/data.tsv) | [DataFlowTest.java](../services/data/src/test/java/com/weavo/data/access/DataFlowTest.java) | `data-denied` |
| [ingestion](../services/ingestion/src/test/resources/acceptance/ingestion.tsv) | [IngestionFlowTest.java](../services/ingestion/src/test/java/com/weavo/ingestion/collection/domain/IngestionFlowTest.java) | `ingestion-revision` |
| [crawler](../services/crawler/src/test/resources/acceptance/crawler.tsv) | [CrawlerFlowTest.java](../services/crawler/src/test/java/com/weavo/crawler/collection/application/CrawlerFlowTest.java) | `crawler-two-of-three` |
| [analysis](../services/analysis/src/test/resources/acceptance/analysis.tsv) | [AnalysisFlowTest.java](../services/analysis/src/test/java/com/weavo/analysis/job/AnalysisFlowTest.java) | `analysis-initial` |

서채원·김어령은 Auth와 Control을 함께 맡는다. 가입 코드 유효 시간과 최신값 응답 누락을 먼저 읽는다. 김다은·박민서는 Ingestion과 Data를 함께 맡는다. 적재 모드와 권한 확인 실패를 먼저 읽는다. Analysis·Crawler는 도학규가 맡는다.

Crawler의 최초 수집·상세 페이지·무한 스크롤 시나리오는 Chromium에서 로컬 테스트 페이지를 연다. Crawler 폴더에서 `./gradlew installChromium`으로 브라우저를 설치한 뒤 테스트를 실행한다.

## 2. 명세에서 테스트 찾기

[전달 흐름](service-message-flows.md) 3.5에서 최신값을 조회하는 경우를 확인한다. `3.5:3b`는 3.5의 3b 행이다. 같은 행의 `15.5,16.1`은 [메시지 계약](service-message-contracts.md)의 절 번호다. `11.2#3`은 11.2의 세 번째 경합 조건이다. HTTP에서 출발하면 [경로별 대표 시나리오](contracts/acceptance-http.tsv)를 먼저 본다.

각 TSV 행은 탭으로 구분한 ID, 흐름과 단계, 계약 절, 어댑터 이름, 상황, 입력 JSON, 기대 결과 JSON 순서다. 한 행에서 여러 단계를 다룰 수 있고 같은 단계에 여러 예외가 있다. `input`과 `expected`는 테스트용 조건과 관측 결과다. 실제 필드명과 HTTP 본문은 [계약](contracts/README.md)을 따른다.

예를 들어 `control-latest-missing`은 연결 두 개를 요청했는데 한 개만 돌아온 경우다. 이 테스트는 응답 대상 검증까지만 수행한다. 이후 발행도 막혔는지는 `control-latest-error`처럼 별도의 응용 서비스 테스트에서 Outbox를 읽어 확인한다. 모든 대상이 응답에 있고 한 대상의 저장값만 빈 배열이면 그 대상은 FULL이다.

## 3. 구현하면서 테스트 연결하기

1. 자기 서비스에서 `./gradlew acceptanceTest -Pscenario=control-create`처럼 하나를 고른다. 처음에 `미연결`이 나오면 해당 서비스의 `*FlowTest`를 연다.
2. 같은 입력을 다루는 테스트를 한꺼번에 구현하기 어렵다면 시나리오 ID 하나만 `FlowSuite.tests`의 맵에 연결한다. 여러 행이 실제로 같은 입력 처리와 관측을 공유하면 네 번째 열의 이름으로 등록한다. 개별 ID가 우선이다.
3. 입력에서 테스트 데이터를 만든 뒤 실제 API·유스케이스를 호출한다. 다른 서버의 응답은 로컬 대역에서 준비한다. 확인 대상인 자기 서비스는 대역으로 교체하지 않는다.
4. 테스트가 반환할 값은 실제 응답, 처리 후 조회한 행 수와 상태, 발행 대기 메시지, S3 객체 등이다. 예를 들어 같은 키로 두 번 생성했을 때 두 응답의 project_id를 비교하고 해당 소유자의 새 프로젝트·출처·분석 작업 수를 조회한다. 기대값을 결과로 직접 반환하지 않는다.
5. `FlowSuite`는 객체 키와 값, 배열 순서까지 비교한다. 순서가 보장되지 않는 처리는 정렬한 결과나 건수로 검사한다. 승인 지연, 같은 이벤트 재전달, 대상 누락도 실행한다. 마지막에 `./gradlew spotlessCheck test`로 회귀 검사를 한다.

등록 방법은 `AuthFlowTest`의 코드 유효 시간 사례를 참고한다.

```java
"codeWindow", input -> {
    var issued = Instant.parse("2026-01-01T00:00:00Z");
    var window = new VerificationWindow(issued, input.path("failures").intValue());
    return Map.of(
        "allowed", window.allowsAttemptAt(issued.plusSeconds(input.path("ageSeconds").intValue())),
        "proofSeconds", VerificationWindow.PROOF_TTL.toSeconds());
}
```

## 4. 다른 서비스의 입력을 만드는 방법

[테스트 전용 모듈](../services/shared/test-support/src/main/java/com/weavo/testing/)은 서비스의 `testImplementation`에만 포함한다.

- `Messages.example("ingestion.execute")`는 문서의 payload를 복사해 envelope에 넣는다. `Messages.resultFor(command, "ingestion.completed")`로 작업 ID를 연결한다. 재전달은 처음 만든 메시지 그대로 수행한다. 새 호출마다 결과 이벤트 ID가 바뀔 수 있다. 예시 시각은 고정되어 있으므로 실행 기한을 검사할 때는 테스트 시계와 `example(name, start)`를 맞춘다. 다른 대상이나 새 시도로 바꿀 때는 본문 식별자·시각·객체 키도 함께 바꾼다.
- `StorageExamples`는 [S3 문서](s3-storage-contract.md)의 중간 결과·검증 샘플·실패 원문·manifest를 복사한다. 각 예시는 독립적이다. 대상을 확인하고 본문과 참조를 함께 준비한다. 실제 버킷과 개발 큐에 예시를 보내지 않는다.
- `HttpStub`는 임시 로컬 주소에서 HTTP 메서드·경로·호출 순서를 확인한다. `ControlFlowTest`와 `DataFlowTest`에 사용 예가 있다. 권한 헤더 검사는 기존 `ProjectAccessClientTest`도 참고한다.
- Control과 Ingestion의 `ReceiptBoundaryIntegrationTest`는 실제 PostgreSQL에서 중복 키 경합과 롤백을 검사한다. 기능 구현 후에는 실제 수신 핸들러로 같은 상황을 재현하고 처리 결과와 후속 메시지를 확인한다.

## 5. 추가 검증

```sh
# 저장소 루트에서 실행
python3 docs/contracts/validate.py
services/control/gradlew -p services/shared/test-support spotlessCheck test
services/control/gradlew -p services/shared/test-support localFlowTest
services/analysis/gradlew -p services/analysis browserSmokeTest
services/crawler/gradlew -p services/crawler browserSmokeTest
```

Python 패키지는 [계약 검사 안내](contracts/README.md)를 따른다. 문서 검사는 20개 흐름의 단계 번호·HTTP 경로·메시지 예시·경합 조건이 목록에 연결되는지 확인한다. 실제 업무 동작과 별도로 해석한다.

공통 `localFlowTest`는 로컬 4566 포트의 LocalStack에 무작위 이름의 임시 큐와 버킷을 만들고 종료할 때 정리한다. SQS 본문 왕복과 미확인 메시지 재전달, S3 manifest 읽기를 검사한다. 우선·정기 큐 선택은 `shared/worker-runtime`의 `AwsJobTransportTest`로 확인한다. `WEAVO_QUEUE_TEST_AWS=http://127.0.0.1:4566`을 설정하면 로컬 큐 두 개를 사용하는 테스트도 실행한다.

브라우저 검증에는 로컬 Chromium이 필요하다. [Ingestion 연동 예제](../services/ingestion/README.md)는 LocalStack과 [격리 파서](../services/parser-executor/README.md)가 필요하다. 실제 외부 모델, 메일, 운영 AWS, 전체 서비스 간 종단 검증은 각각 별도 환경에서 실행한다.
