[백엔드 개발 지도](../docs/backend-architecture.md)에서 전체 흐름을 확인한 뒤 [Auth](auth/ARCHITECTURE.md), [Control](control/ARCHITECTURE.md), [Ingestion](ingestion/ARCHITECTURE.md), [Data](data/ARCHITECTURE.md) 중 맡은 서비스의 첫 테스트부터 실행하세요.

여러 백엔드 서비스에서 공유하는 Java 모듈은 `shared/`에 둡니다. [worker-runtime](shared/worker-runtime/)은 Analysis·Crawler의 작업 처리와 Control·Ingestion의 로컬 AWS 연결에 사용합니다. [http-api](shared/http-api/)는 웹 오류 형식과 Control·Data의 JWT 및 계정 검증을 제공합니다.

[site-access](shared/site-access/)는 Analysis와 Crawler의 공개 사이트 HTTP·Chromium 접근에 사용합니다.

[흐름 테스트 시작하기](../docs/backend-flow-tests.md)에서 시나리오를 고르고, `acceptanceReport`로 실행 결과와 미연결 범위를 확인하세요. [test-support](shared/test-support/)는 테스트에서만 사용하는 모듈입니다.
