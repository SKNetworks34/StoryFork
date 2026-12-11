# World Service 구현 지침

`backend/world-service/**`에 적용한다. [루트 공통 지침](../../AGENTS.md)을 함께 따른다.

- 담당: WorldStudio·옛 설정집(세계관) 정본. 공개 API 경로·응답은 Content에 있던 것을 유지한다(라우팅 이관은 P3-2b).
- Kotlin 패키지는 `ai.storyfork.world`다.
- 인증: 사용자 Bearer는 `CoreAuthClient`로 Core `POST /internal/v1/auth/verify`를 호출한다(`WORLD_SERVICE_TOKEN`). Content→World 내부 API는 `X-Content-Service-Token`=`CONTENT_WORLD_SERVICE_TOKEN`(D9). 운영은 `X-Operations-Service-Token`, AI 콜백은 `X-Internal-Token`. World→Content 포트는 `X-World-Service-Token`=`WORLD_SERVICE_TOKEN`.
- Flyway: Content와 같은 `DATABASE_*`·`worldstudio` 스키마를 쓴다. **P3-2a에서는 `spring.flyway.enabled=false`**(Content가 `world_studio_schema_history`를 migrate). JPA는 `validate`. P3-2b에서 world-service로 migrate를 넘긴다. SQL은 `classpath:db/migration/worldstudio`.
- 시더(`GenreTemplateSeeder`·`ExpandedTemplateSeeder`·`SampleWorldSeeder`): 기본 꺼짐(`app.worldstudio.seeders-enabled` / `expanded-seed-enabled` / `sample-world-link-enabled`). Content가 아직 시드한다. P3-2b에서 켠다.
- 로컬: `./gradlew unitTest --tests 'ai.storyfork.world.<대상>' --no-daemon`으로 순수 단위만 실행한다. 통합은 CI `integrationTest`.
