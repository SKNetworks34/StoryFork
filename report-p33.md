# P3-3 보고서 — 옛 설정집 world-service 이관 (#39)

## 변경

- World: `legacy` 패키지(Entity/Repo/Service)·`InternalLegacyWorldPortController`·`LegacyWorldConfig`(`world_legacy_schema_history` V1~V4, 샘플 V4).
- Content: `WorldService`/`WorldCheckpointService`는 조율만. `LegacyWorldClient` HTTP. 첨부·용량·작품생성은 World ensure/존재확인 후 Content 커밋.
- SQL: Content V3=`work_world_history`만, V26 삭제(결번), V15 reading·V16 샘플에서 setting_* 제거. fork/proposal/attachment soft FK. 샘플 로더가 world V4로 분리.
- 테스트·CI 하드코딩 48 migrations / V26 제외 / 경계 allowlist / sample-data·extraction baseline.

## 동작

- 공개 `/api/v1/works/.../settings`는 Content → World internal. World EMF는 Content 표를 쓰지 않음.
- 작품 생성: World `ensureForWork` 후 Content TX(`work_world_history`). 쓰기: Content가 회차 확보 → World 한 번 → Content 효과(락 안 HTTP 없음).

## 검증

- `content-service`/`world-service` `compileTestKotlin`
- content: worldclient·Attachment·Storage·ContentBoundary·WorkUpdateMetadata·SampleSeed*
- world: `ai.storyfork.world.legacy.*`
- Python: `infrastructure.sample-data.test_import`, `infrastructure.ci.test_content_extraction`
- CSRF mutation 기대(34) 변경 없음

## 한계·남은 일

- 개발·시연 DB 재적재 필요(이력 분리). Compose는 world→content healthy 유지(순환 depends_on 없음).
- hosted ContentMigration/Postgres·시스템 시나리오는 CI.

## 한 줄

옛 설정집 정본·Flyway를 world-service로 옮기고 Content는 soft FK·HTTP 조율만 남겼다.
