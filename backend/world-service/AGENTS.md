# World Service 구현 지침

`backend/world-service/**`에 적용한다. [루트 공통 지침](../../AGENTS.md)을 함께 따른다.

- 담당: WorldStudio·옛 설정집(세계관) 정본. 공개 API 경로·응답은 Content에 있던 것을 유지한다(라우팅 이관은 별도 단계).
- Kotlin 패키지는 `ai.storyfork.world`다.
- 인증: `CoreAuthClient`로 Core `POST /internal/v1/auth/verify`를 호출한다. 사용자 Bearer와 `X-World-Service-Token`(`WORLD_SERVICE_TOKEN`)을 함께 보낸다. Core 토큰 허용 목록 추가는 Core 쪽 후속 작업이다.
- Flyway: Content와 같은 `DATABASE_*`를 쓰고 이력 표로 소유를 나눈다. 위치·이력 표는 이관 단계에서 채운다(지금은 `spring.flyway.enabled=false`).
- 로컬: `./gradlew unitTest --tests 'ai.storyfork.world.<대상>' --no-daemon`으로 순수 단위만 실행한다.
