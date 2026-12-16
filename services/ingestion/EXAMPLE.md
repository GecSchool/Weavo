# Ingestion 수신과 추출 예제

## 기본 테스트

`services/ingestion`에서 실행합니다. 공지 예제의 기본 테스트는 메모리 객체와 파서 대역을 사용합니다.

```bash
./gradlew test --tests '*NoticeSnapshotExampleTest'
```

1. [수신 메시지](src/test/resources/notices/command.json)의 parent_job_id와 snapshot_ref로 [manifest](src/test/resources/notices/manifest.json)의 원래 수집 시도를 확인합니다.
2. [NoticeSnapshotExample](src/test/java/com/weavo/ingestion/example/NoticeSnapshotExample.java)은 참여 출처와 실패 표시를 검사하고 목록의 전체 CSS 일치 결과에서 item_index를 다시 선택합니다.
3. 상세 consumers의 출처 및 필드 ID가 맞는 객체를 읽습니다. 제목에서 공지 표시를 제거하고 본문과 함께 [예상 결과](src/test/java/com/weavo/ingestion/example/NoticeFixtures.java)에 대조합니다.
4. [실패 테스트](src/test/java/com/weavo/ingestion/example/NoticeSnapshotExampleTest.java)에서 잘못된 작업·버킷·시도·상세 연결 및 실패 행 제외를 확인합니다.

## LocalStack과 격리 파서

Docker Desktop과 로컬 LocalStack을 시작합니다. [파서 실행 안내](../parser-executor/README.md)에 따라 Java 21 이미지를 받고 installDist를 실행합니다. 첫 터미널에서 `WEAVO_PARSER_ALLOWED_TOKENS`에 테스트용 임시 토큰을 설정하고 게이트웨이를 실행합니다. 두 번째 터미널에는 같은 값을 `WEAVO_PARSER_TOKEN`으로 설정합니다. 기본 게이트웨이 주소는 http://127.0.0.1:8095 입니다.

```bash
./gradlew localFlowTest
```

[LocalNoticeFlowTest](src/test/java/com/weavo/ingestion/example/LocalNoticeFlowTest.java)는 localhost:4566에 매번 새 큐와 버킷을 준비합니다. SQS에서 작업을 받고 S3의 목록과 상세를 읽어 격리 파서로 처리합니다. 제목은 ‘수강신청 안내’, 본문은 ‘신청은 월요일부터 가능합니다.’입니다. 성공 시 메시지를 확인 처리하고 테스트 종료 시 임시 자원을 정리합니다.

예제는 테스트 소스에서 APPEND와 공지 제목·본문 두 필드만 다룹니다. 실제 워커는 승인 규칙, 기한, 멱등 처리와 적재를 검증하고 DB 변경·receipt·결과 Outbox가 확정된 뒤에 메시지를 확인 처리합니다. 실제 수집부터 적재까지는 #15의 검증 대상입니다.

기본 필수값 검사 예제는 [RequiredFieldValidatorTest](src/test/java/com/weavo/ingestion/example/RequiredFieldValidatorTest.java)에 있습니다.
