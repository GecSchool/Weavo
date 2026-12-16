서비스 프로젝트를 이 폴더에 구성합니다.

여러 백엔드 서비스에서 공유하는 Java 모듈은 `shared/`에 둡니다. [worker-runtime](shared/worker-runtime/)은 Analysis·Crawler의 작업 처리와 Control·Ingestion의 로컬 AWS 연결에 사용합니다. [http-api](shared/http-api/)는 웹 오류 형식과 Control·Data의 JWT 및 계정 검증을 제공합니다.

[site-access](shared/site-access/)는 Analysis와 Crawler의 공개 사이트 HTTP·Chromium 접근에 사용합니다.
