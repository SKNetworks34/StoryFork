# World Service 구현 지침

`backend/world-service/**`에 적용한다. [루트 공통 지침](../../AGENTS.md)을 함께 따른다.

- 담당: WorldStudio·옛 설정집(세계관) 정본. 공개 API 경로·응답은 Content에 있던 것을 유지한다(라우팅 이관은 P3-2b).
- Kotlin 패키지는 `ai.storyfork.world`다.
- 인증: 사용자 Bearer는 `CoreAuthClient`로 Core `POST /internal/v1/auth/verify`를 호출한다(`WORLD_SERVICE_TOKEN`). Content→World 내부 API는 `X-Content-Service-Token`=`CONTENT_WORLD_SERVICE_TOKEN`(D9). 운영은 `X-Operations-Service-Token`, AI 콜백은 `X-Internal-Token`. World→Content 포트는 `X-World-Service-Token`=`WORLD_SERVICE_TOKEN`.
- Flyway: Content와 같은 `DATABASE_*`를 쓴다. WorldStudio는 `worldstudio` 스키마·`world_studio_schema_history`, 옛 설정집은 **`worldlegacy` 스키마**·`world_legacy_schema_history`(둘 다 빈 전용 스키마에서 시작해 baseline 없음). `WorldStudioConfig`·`LegacyWorldConfig`가 기동 시 각각 migrate한 뒤 JPA `validate`한다. Spring `spring.flyway.enabled=false`이며 프로그램 Flyway만 쓴다. Content는 이 두 스키마를 migrate하지 않는다.
- 옛 설정집 마이그레이션은 V1~V3뿐이고 샘플은 SQL 이력이 아니라 `LegacySampleSeeder`(`sample-world-link-enabled`, Content V16 예약이 있을 때만 `legacy-sample-world.sql`을 한 TX로 실행, 같은 id가 있으면 건너뜀)가 넣는다. Content 표를 읽지 않는다.
- 시더(`GenreTemplateSeeder`·`ExpandedTemplateSeeder`·`SampleWorldSeeder`): 시연용으로 기본 켠다(`app.worldstudio.seeders-enabled`·`expanded-seed-enabled`·`sample-world-link-enabled`, 기본 `true`). Content의 `SampleSeedMigrationCallback`은 샘플 **예약**만 `content_schema_history`(V16)에서 한다. 자동 연결·템플릿·확장 적재는 World 시더가 담당한다.
- 로컬: `./gradlew unitTest --tests 'ai.storyfork.world.<대상>' --no-daemon`으로 순수 단위만 실행한다. 통합은 CI `integrationTest`.