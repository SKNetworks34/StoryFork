# World 서비스 분리 계약 (조사·내부 API·이관 순서)

근거: 원본 #896 · 사용자 결정 2026-12-11 · [DEC-65](decisions.md)(제안) · [서비스 경계](service-boundaries.md)

고정 제약: 공개 API 경로·응답 유지 · Flyway 이력 표로 소유 분리 · 분산 트랜잭션·새 브로커·새 production 의존성 금지 · AI 무변경 목표.
**DB:** 같은 PostgreSQL·`DATABASE_URL` 공유 제약은 [DEC-71](decisions.md)로 대체한다. World는 `storyfork_world`·`WORLD_DATABASE_*`(프로세스에는 기존처럼 `DATABASE_*`)를 쓴다.

상태: **P3-7 Content 잔여 world 코드·허용 목록 정리 완료(브랜치 `refactor/world-content-cleanup`)**. WorldStudio(P3-2b)·옛 설정집(P3-3) 이관 뒤 Content에 남던 미사용 정본 코드·중복 테스트를 지웠다. Content는 `worldclient` HTTP·공개 경로 프록시·샘플 예약·연결 오케스트레이션만 남긴다.

---

## 1. 조사 요약

| 축 | 규모(대략) | 비고 |
|---|---|---|
| (a) Content 비-world → `world.*` | import 줄 ~108 / 파일 33 | 서비스 호출 중심은 아래 표 |
| (b) `world.*` → 비-world | import 줄 ~78 / 파일 23 | WorkAccess·WorkWorld·WorkRepository·Episode·첨부·Publication·Outbox·CoreNickname·Genre 등 |
| world 패키지 | Kotlin ~다수 | WorldStudio + 옛 `WorldService`/`setting_*` |
| 테스트 | `world` import ~122, world 경로 테스트 ~275 | unit + Postgres/HTTP 통합 혼재 |

---

## 2. (a) world 밖 → `world.*` 호출

경로 기준: `backend/content-service/src/main/kotlin/ai/storyfork/content/`. Tx = Content TM / WorldStudio TM / 없음.

| 파일:줄(대표) | 호출 | Tx 경계 | 목적 | 분리 후 |
|---|---|---|---|---|
| `work/service/WorkWorldService.kt:57–93` | `StudioWorldRepository.findById` · `linkedWorkIds` | Content | 연결 정본 `work.world_studio_id` 쓰기·조회, 소유 세계관 확인 | Content 유지; 소유 확인은 World `GET …/owned` |
| `WorkWorldService.kt:100–126` | `PublicWorldService.reader*` · `inheritedWorld` | Content 판정 후 WorldStudio 읽기(겹치지 않음) | 독자 위키·Fork 이어받기 | Content→World 공개/이어받기 API |
| `WorkWorldService.kt:153–221` | `PublicWorldService.inheritedSource` · `WorldStudioService.create/edit/delete` · `WorldService.followingSettings` | ①Content 확인 → ②World 읽기/쓰기 → ③Content 연결; 실패 시 soft delete | Fork 세계관 독립·보상 삭제 | 동일 순서 HTTP; 보상 `DELETE` soft |
| `work/controller/WorkWorldController.kt:23–64` | `WorkWorldService.*` | 컨트롤러 | 공개 작품 하위 세계관 경로 | **Content 유지**(프록시/오케스트레이션) |
| `work/service/WorkService.kt:149` 등 | 옛 `WorldEntity` 생성 | Content | 작품 생성 시 설정집 행 | World 옛 API 또는 Content 유지(열린 질문) |
| `work/service/GenreService.kt:36` | `StudioWorldRepository.worldCounts` | Content 쓰기와 World 읽기 비겹침 | 장르별 세계관 사용 수 | Content→World `GET …/genre-counts` |
| `attachment/service/CardAttachmentService.kt:29` | `WorldStudioService.hasCard` | WorldStudio 확인 후 Attachment(Content) | 카드 첨부 인가 | Content→World `POST …/has-card` |
| `manuscript/…/ManuscriptImportService.kt:97` | `WorkWorldService.linkedWorldId` + 전처리 시작 | Content 저장 후 | 가져오기 후 세계관 구축 | Content 유지(전처리→World) |
| `preprocessing/…/PreprocessingService.kt` | `ManuscriptBuildService.*` · `WorkWorldService.inheritsWorld` | Content job + WorldStudio build 교차, AI 호출 중 Tx 미개방 | 최초/업데이트 구축 | build API → World; job 오케스트레이션 Content |
| `serial/…/SerialRunner.kt:295–315` | `WorldStudioService.draft` · `WorkWorldService.inheritedWorld` · `shownCardEpisode` | Tx 밖 읽기 | 자율연재 문맥·누설 검사 | Content→World draft/inherited |
| `writingai/…/WritingAiService.kt:120` | `WorkWorldService.linkedWorldId` · `WorldStudioService.hasCard` | 인가만 | `page.world` 카드 확인 | Content→World |
| `fork/…/ForkLeakReferenceService.kt:47` | `PublicWorldService.hiddenCardTitles` | 읽기 | 운영 누설 표본 | Content→World |
| `fork/…/ForkService.kt` | `WorldService` DTO/설정 | Content Fork Tx | 옛 설정집 Fork 경로 | World 옛 API |
| `imagegeneration/…/ImageJobService.kt:58` | `WorldStudioService.draft` | 읽기 | 이미지 작업 문맥 | Content→World |
| `imagegeneration/…/ImageReferences.kt:50` | `WorldCoverService.read` | 읽기 | 표지 바이트 | Content→World cover |
| `search/…/SearchIndexJob.kt:43` | `PublicWorldService.searchEntries` | Tx 밖 | 공개 세계관 색인 | Content→World search-entries |
| `search/…/SearchCandidates.kt` | `searchTerm` | — | 검색어 정규화 | 공유 유틸 복사 또는 World |
| `plan/…/StoryPlanService.kt:76` | `WorldService.read` | Content | 플롯 설정 id 허용 | World 옛 read |
| `episode/…/EpisodeWorldBasisService.kt:53` | `WorldStudioService.revisionSummary` | WorldStudio | 회차 세계관 기준 버전 | Content→World |
| `context/…/ContextService.kt` | `WorldService` + `SettingPayload` | Content | 스토리 문맥 설정 | World 옛 |
| `storage/…/StorageUsageService.kt` | `SettingDocumentRepository` · `SettingCardDraftRepository` | 읽기 집계 | 용량 | World 집계 API 또는 Content 합산 |
| `mcp/WorldStudioMcpTools.kt` | `WorldStudioService` · `PublicWorldService` · `WorkWorldService.linkedWorkIds` | 도구별 Service Tx | MCP 세계관 | Content MCP 위임→World |
| `mcp/WorldMcpTools.kt` | `WorldService` · `WorldCheckpointService` | 동일 | 옛 설정집 MCP | 위임→World |
| `mcp/WorkMcpTools.kt` | `WorkWorldService` · DTO | Content+World | link/inherited/wiki | Content 유지·World 호출 |
| `mcp/McpAiCards.kt` | DTO·`aiCardType` | — | AI 카드 변환 | Content 유지(DTO 공유/복사) |
| `_common/…/ContentPersistenceConfig.kt` | worldstudio Entity·Flyway 의존 | 기동 | Content EMF가 world 리포지토리·Entity 포함 | world leaf/Entity 이관 후 제거 |

---

## 3. (b) `world.*` → world 밖

| 파일 | 바깥 의존 | 목적 | 분리 후 |
|---|---|---|---|
| `PublicWorldService` | `WorkAccessService` · `WorkRepository` · `PublicationService` · `CoreNicknameService` · `ContentImageRepository` · `AttachmentStorageClient` · `SearchCandidates` | 공개 기준 회차·연결 작품·닉네임·이미지·검색어 | World→Content: 연결·마지막 발행 회차·작품 공개 여부; 닉네임은 Core 직행 또는 Content 대행(열린 질문); 이미지/첨부는 아래 (c) |
| `WorldStudioService` | `GenreRepository` | 공개 설정 시 활성 장르 | World→Content `GET /internal/v1/genres/active` 또는 기존 공개 genres |
| `WorldStudioController` | `WorkWorldService.linkedWorkIds` | 응답 `linkedWorkId` | World→Content links |
| `InternalWorldStudioService` | `WorkWorldService` · `ContentEventOutboxRepository` | 운영 목록 linkedWorkId · 제한 변경+알림 | links→Content; outbox→Content enqueue |
| `ManuscriptBuildService` | `WorkAccessService` · `WorkRepository` · `WorkWorldService` | 소유·연결·원고 소스 | World→Content work/episodes; 연결은 Content |
| `WorldDocFillService` | `WorkWorldService` · `EpisodeService` | 연결 작품 원고 발췌 | World→Content episodes text |
| `WorldCoverService` / `WorldCardImageService` / `domain/WorldCover` | `AttachmentStorageClient` · 업로드 헬퍼 · `CoverModerationClient` | MinIO·모더레이션 | 클라이언트 이관 또는 Content 스토리지 내부 API(열린 질문) |
| `WorldCheckpointService` | `WorkAccessService` | 작품 소유 | World→Content own |
| `WorldService`(옛) | work/episode/fork/episode_version repos · helpers | 설정집 CRUD·체크포인트 | 이관 시 repo 동반 또는 Content API(옛 경로) |
| `CardCategoryService` | work `nextNumberedCode`·emoji helpers | 코드 생성 | 헬퍼 복사 |
| `SampleWorldLinker` / `SampleWorldSeeder` | `WorkWorldService` | 샘플 연결 | Content link API |
| `SettingCardDraftRepository` | `StorageItem` DTO | 용량 | DTO 공유 |
| controllers exception | `_common` ContentFailure | 오류 매핑 | world-service 공통 오류 모듈 |

---

## 4. (c) DB 소유·경계 넘는 FK/JOIN

### World로 옮길 Flyway leaf(이력 표 포함)

**기동(P3-2b 이후):** world-service `WorldStudioConfig`가 `world_studio_schema_history`로 migrate한다. Content는 이 leaf를 migrate하지 않는다(샘플 행 예약만 `content_schema_history`·V16).

| Leaf / 이력 | 주요 테이블 | 비고 |
|---|---|---|
| `db/migration/worldstudio` · `world_studio_schema_history` | `worldstudio.world`·draft·card*·relationship*·revision*·`relationship_state`·initial_*·`manuscript_build_*`·`world_review_result`·`card_category`·cover/image·seed markers 등 | Neo4j 관계 포함 |
| `db/migration/world` · `world_legacy_schema_history`(P3-3) ✅ | `worldlegacy.world`·`setting_*`·`world_checkpoint` | **전용 스키마 `worldlegacy`**(WorldStudio와 같이 빈 스키마에서 이력 시작 → baseline 불필요). Content `work_world_history`만 `content_schema_history` V3(soft `world_id`) |

### Content에 남는 것

| 항목 | 위치 | 관계 |
|---|---|---|
| `work.world_studio_id` | `work/V37` | UNIQUE, FK 없음. **연결 정본(Content)** |
| `fork_world_reference` | `fork/V6` | Content. source_world_id는 soft 참조 |
| `checkpoint_setting` / `fork_source_setting` | fork·episode_version | 옛 `setting_document` 참조 — 서비스 경계 JOIN 금지, 읽기는 API |
| `preprocessing_job`(V41) | preprocessing | Content 오케스트레이션. build job id는 worldstudio 쪽과 미러 |
| `content_event_outbox` | interest/work | Content 소유. World는 HTTP로 enqueue |
| `setting_attachment` | `settingattachment` | **Content 잔류 권장**. `world_card_id` soft(CHECK, FK 없음). 인가만 World `hasCard` |
| `content_image` | `contentimage` | **Content 잔류 권장**(일반 콘텐츠 이미지). 세계관 카드 대표는 `worldstudio.setting_card_image` |

### 경계를 넘는 JOIN(코드/쿼리)

| 현재 | 문제 | 대체 |
|---|---|---|
| `GenreService` ← `StudioWorldRepository.worldCounts` | Content Tx에서 worldstudio 집계 | World genre-counts API |
| `WorkWorldService` ← `studios.findById` | Content가 worldstudio 행 직읽기 | World owned/exists |
| `PublicWorldService` ← `WorkRepository.lastPublishedOfPublicWorks` 등 | World가 work 조인 | Content basis/links API |
| `StorageUsageService` ← setting_document + setting_card_draft | 양측 집계 | World usage + Content 합산 |
| `PreprocessingJobRepository` ← `ManuscriptBuildJob` 엔티티 | Content가 worldstudio 엔티티 import | World build status API |

---

## 5. (d) 공개 경로 라우팅

현재 Content(:8081)로 가는 세계관 관련(nginx·Vite 동일 취지).

### Nginx → world-service로 직접(권장)

| 경로 | 비고 |
|---|---|
| `/api/v1/world-studios` · `/api/v1/world-studios/**` | 소유자 WorldStudio(:8083). **카드 첨부** `…/cards/{cardId}/attachments`만 nginx 정규식으로 **Content(:8081)** 예외(D10, `frontend/nginx.conf` 등) |
| `/api/v1/public/world-studios` · `/**` | 공개 세계관 |
| `/api/v1/public/card-categories` · `/**` | 카드 카테고리 |

운영 공개 API `/api/v1/operations/world-studios`·`card-categories`는 **Operations(:8082) 유지**. 백엔드는 `OPERATIONS_WORLD_BASE_URL`로 World `/internal/v1/world-studios`·`card-categories`를 직접 호출(Content 프록시 없음, §12 #10).

### Content 유지(작품 하위·오케스트레이션)

| 경로 | 수신 | 이유 |
|---|---|---|
| `PUT /api/v1/works/{id}/world-studio` | Content | 연결 정본 |
| `GET /api/v1/works/{id}/inherited-world` · `POST …/detach` | Content | Fork+연결+보상 |
| `GET /api/v1/public/works/{id}/world-cards` · `…/relationships` · `…/world-card-images/{imageId}` | Content | 작품 공개 인가 후 World 위임 |
| `GET /api/v1/works/{id}/world` · `…/settings/**` · 체크포인트 | **Content 유지**(nginx `/api/v1/works` 그대로). P3-3: Content가 World `/internal/v1/content-port/**`로 프록시 |
| `/mcp` | Content | 공개 진입점은 Content뿐이다. World `/mcp`는 내부 전용(DEC-72) |

파일: `frontend/nginx.conf`, `infrastructure/nginx.dev.conf`, `frontend/vite.config.ts`.

---

## 6. (e) MCP · AI

### Content MCP 세계관 도구(위임 대상)

| 도구 | 현재 서비스 |
|---|---|
| `world_studio_list/create/read/edit_draft/save_revision/update_publication/revisions/revision_read` | `WorldStudioService` |
| `world_studio_public_list/public_card_search/public_read` | `PublicWorldService` |
| `world_analysis_*` | InitialWorld* |
| `work_world_read/public_read` · draft/commit/revert · `world_checkpoint_*` | `WorldService`·Checkpoint |
| `work_link_world_studio` · `work_public_world_cards` · `work_inherited_world` · `work_fork_world_change` | `WorkWorldService`(+World) |
| `episode_world_basis_*` | `EpisodeWorldBasisService`→World |

변경 알림: `McpChangeNotice` → `content.mcp.world-changed`(Content outbox). MCP가 Content에 남으면 outbox 경로 유지.

### AI (`backend/ai-service`)

- `app/content_mcp`가 Content `/mcp`만 호출(`world_studio_read`, `linked_world`, `apply_world` 등).
- **권장: AI 코드·URL 무변경.** Content MCP가 World 내부 HTTP로 위임.
- 바꾸려면: AI MCP base를 world로 분리하고 도구를 두 서버에 나누는 이유·비용이 필요(비권장).

위 두 소절은 분리 당시(DEC-65) 기준이다. 지금 방향은 아래 DEC-72다.

### World MCP 도구 — DEC-72

세계관 로직과 DB가 World에 있으므로 도구도 World가 제공한다(2026-12-23 사용자 결정, #85).

```mermaid
flowchart LR
  AI["AI Service<br/>사용자 JWT"] -->|"작품·회차 도구"| C
  AI -->|"세계관 도구"| W
  EXT["외부 에이전트<br/>API Key"] --> N["nginx /mcp"]
  N -->|"그 밖의 도구"| C["Content /mcp"]
  N -.->|"world_studio_* · world_analysis_*"| W["World /mcp"]
  W --> WS["World Service"]
```

점선은 아직 구현하지 않은 목표다. 지금은 nginx만 세계관 도구도 Content `/mcp`로 보낸다. AI는 nginx를 거치지 않고 두 서비스를 직접 부른다(#86, 주소는 `CONTENT_SERVICE_BASE_URL`·`WORLD_SERVICE_BASE_URL`, [계약](content-mcp-contract.md#집필-ai-연결)).

| 항목 | 계약 |
|---|---|
| 도구 | `world_studio_*` 11개·`world_analysis_*` 7개. 이름·설명·입력·응답은 [Content MCP 계약](content-mcp-contract.md#세계관)과 같다 |
| 전송 | Stateless Streamable HTTP `/mcp`(8083). 지금은 nginx·Vite 공개 proxy에 등록하지 않는다 |
| 인증 | 사용자 JWT를 `CoreAuthClient`로 확인한다. 공개 도구 3개는 인증이 없어도 된다. API Key는 401 `API_KEY_NOT_ALLOWED`다. 회원 ID는 도구 인자로 받지 않는다 |
| 오류 | 첫 줄 `HTTP <상태>[ <코드>]`, 둘째 줄 detail |
| `linkedWorkId` | Content `GET /internal/v1/world-port/world-links`로 읽는다. 생성·읽기·초안 수정은 읽지 못해도 성공하며 `linkedWorkId: null`과 `linkedWorkUnavailable: true`를 준다(`null`만으로는 '연결 없음'과 구분되지 않는다. 읽었으면 이 필드는 없다). 목록은 AI가 작품의 세계관을 찾는 데 쓰므로 502 도구 오류다 |
| 변경 알림 | 쓰기 도구 5개가 성공하면 `POST /internal/v1/world-port/events`로 `content.mcp.world-changed`를 한 번 보낸다. 실패해도 도구는 성공이고 로그만 남긴다 |

**Content에 남는 도구:** 옛 설정집 8개(`work_world_*`·`work_setting_*`·`world_checkpoint_*`)와 `work_link_world_studio`·`work_inherited_world`·`work_fork_world_change` 등 작품과 세계관을 함께 다루는 도구다.

**전환 순서(2026-12-23 사용자 결정):** 공개 주소는 `/mcp` 하나로 둔다. World에 추가(#85, 완료) → AI가 세계관 도구만 World로 직접 호출(#86, 완료) → World에 API Key 금지 도구·호출 제한 적용, nginx가 외부 요청을 도구 이름으로 나누고 `tools/list`는 두 서버 것을 합침 → Content의 `WorldStudioMcpTools`와 쓰지 않는 위임 코드 삭제. 그때까지 두 서버의 도구를 함께 고친다.

**한계:**
- Content가 멈추면 목록은 실패하고, 생성·읽기·초안 수정은 연결된 소설을 확인하지 못한 채 성공한다(조회 제한 시간만큼 늦어진다).
- 업무 변경과 알림은 한 트랜잭션이 아니다. 그 사이 장애가 나면 알림이 빠질 수 있다.
- 속도(2026-12-30, 로컬 Compose, 도구마다 50회씩 3번 잰 중앙값의 범위): `world_studio_list`는 Content 경유 55.5~58.5ms → World 직접 52.0~56.6ms, `world_studio_read`는 82.4~87.2ms → 78.6~80.7ms로 약 3~7% 빠르다. p95는 회차마다 순서가 바뀌어 차이를 말할 수 없다.

---

## 7. (f) 테스트 목록(요지)

전수: `rg -l 'ai.storyfork.content.world' backend/content-service/src/test` (~122). 대표:

**단위(kotlin `…/world/*Test.kt` 등):** `WorldStudioService*`·`PublicWorld*`·`ForkWorldCopy*`·`CardCategory*`·`ManuscriptBuild*`·`InitialWorld*`·`GenreTemplate*`·`ExpandedTemplate*`·`SemanticMetadata*`·`Neo4j*`·`WorldCover*`·`WorldDocFill*`·`WorldReview*` · `work/WorkWorld*Test` · `mcp/World*McpToolsTest` · `attachment/CardAttachmentServiceTest` · `episode/EpisodeWorldBasisServiceTest` 등.

**통합/Postgres/HTTP:** `WorldStudio*Postgres*` · `WorldStudioFlyway*` · `InitialWorld*Postgres*` · `ManuscriptBuildStoragePostgres*` · `CardAttachmentHttpIntegrationTest` · java fixture `WorldStudioPostgresFixture` 등.

이관 시: unit은 world-service 모듈로 이동, Content에 남는 오케스트레이션 테스트는 HTTP fake/client로 교체.

---

## 8. 결정 (확정 2026-12-11, D9는 §12 보정 적용)

| # | 권장 | 이유 | 대안 |
|---|---|---|---|
| D1 공개 라우팅 | Nginx가 world 경로를 world-service로 **직접** | hop·장애 면 단순. 기존 Core/Content/Ops 분할과 동일 | Content가 전 구간 리버스 프록시 |
| D2 연결 정본 | `work.world_studio_id` **Content 잔류**. World는 Content links API로 조회 | 1:1·UNIQUE·Fork 잠금이 Content 작품 Tx에 있음 | World에 link 테이블 복제(이중 정본 금지에 위배) |
| D3 삭제 `WORLD_LINKED` | 컨트롤러/서비스: Content `GET …/links?worldId=` → linked면 409, 아니면 World soft delete. **Tx 비겹침 유지** | 현행 `links.linkedWorkIds` 후 `delete(linked)`와 동일 | Content가 delete를 오케스트레이션(World만 실행) |

> D3 한계(현행 보존): 연결 확인과 삭제 사이에 다른 요청이 연결하면 삭제된 세계관을 가리키는 작품이 남을 수 있다. 현재 Content도 두 트랜잭션을 겹치지 않아 같은 경합이 있으며(`WorkWorldService.link`의 `findById`가 `deletedAt`을 거르는 것이 유일한 방어) 이관은 동작 보존이 목표라 새 잠금을 만들지 않는다. 필요하면 별도 이슈로 다룬다.
| D4 Fork detach | ①Content 확인 ②World inheritedSource ③World create+edit ④Content connect; 실패 시 World soft delete | 현행 보상과 동일, HTTP 순차 | Content 프록시 단일 엔드포인트가 내부에서 동일 순서 |
| D5 원고 구축 | `manuscript_build_*`·적재는 World. Content `preprocessing_job`이 World build API 호출. AI 콜백 URL은 World `/internal/v1/ai/manuscript-build/**`로 이전(AI는 base path만 설정) | 스키마가 이미 worldstudio | 콜백은 Content가 받아 World에 전달(AI 완전 무변경, hop+1) |
| D6 공개 `stable/stillCurrent` | World `PublicWorldService` 내부 재시도 유지. 연결·발행 회차는 요청마다 Content basis API | 현행 최대 3회 재읽기 | Content가 공개 응답을 조립(비권장, hop 많음) |

> D6 한계(현행 보존): `stillCurrent`는 확정 버전 id·연결 유무만 재검증한다. 제한·공개·작품 공개 상한·외부 조회(닉네임·표지·카드 이미지) 뒤 변화는 Content 원본과 같이 보지 않는다. 이관은 동작 보존이 목표라 P3-2a에서 범위를 넓히지 않는다.
| D7 제한+outbox | World가 제한 커밋 후 Content `POST /internal/v1/world-port/events`로 outbox. 요청마다 안정 키 `idempotencyKey`(`world-restriction:<worldId>:<restricted\|unrestricted>:<제한 변경 시각 ms>`)를 싣고 Content는 같은 키를 한 번만 저장한다(이미 있으면 200). 응답이 없거나 5xx면 같은 키로 재시도(최대 3회), **확정적 4xx일 때만** 제한을 되돌리고 오류를 낸다. 재시도까지 실패하면 제한은 유지하고 502를 돌려 운영자가 다시 누르게 한다(같은 키라 알림 중복 없음) | outbox 소유 Content·MQ 계약 유지 | World가 같은 DB의 `content_event_outbox`에 직접 insert(이력 소유 모호) |

> D7 경합(P3-2b에서 Flyway 이관과 함께 고침; P3-2a는 트래픽 없음): (a) A의 늦은 확정 4xx가 B·C의 제한 변경까지 되돌릴 수 있음 → 제한 변경 식별자 열을 두고 비교해 되돌린다. (b) 502 뒤 같은 요청을 다시 보내면 `changed=false`라 알림이 저장되지 않음 → 미완료 알림과 키를 저장한다.
| D8 MCP | (DEC-72로 대체, [World MCP 도구](#world-mcp-도구--dec-72)) **`/mcp` Content 단일.** 세계관 도구만 World 내부 API 위임 | AI·DEC-49 무변경 | World 별도 `/mcp`(AI 설정·도구 목록 분기) |
| D9 내부 인증 | 호출 서비스마다 전용 토큰(§12). Content→World: `X-Content-Service-Token`=`CONTENT_WORLD_SERVICE_TOKEN`(Core용 `CONTENT_CORE_AUTH_TOKEN`과 분리해 World가 Core 크레딧 자격을 갖지 않게 한다). World→Core·Content: `X-World-Service-Token`=`WORLD_SERVICE_TOKEN`. 운영→World: 기존 `X-Operations-Service-Token`. AI→World(콜백): `X-Internal-Token` | 기존 헤더 관례 | 공용 `INTERNAL_TOKEN`만(주체 구분 약함) |
| D10 첨부 | `setting_attachment`·CardAttachment **Content**. Nginx에서 attachments만 Content로 | 첨부는 AttachmentService 재사용 | 첨부까지 World 이관(MinIO 클라이언트 복제) |

타임아웃: Content↔World 연결 1s · 읽기 3s(일반), draft/inherited/public detail 12s, **초기 분석(analyze) 20s**(World→AI 12s보다 길어 World 오류가 먼저 도착), manuscript load/build 75s. Core 닉네임과 동일 계열.

한계(고치지 않음): World 5xx는 Content가 그대로 통과한다(502로 덮지 않음). `WorkWorldService` 재연결은 prior 읽기와 marker·두 번째 트랜잭션 사이에 prior를 다시 보지 않아 경합 시 marker를 건너뛸 수 있다. WorldPort 구축 완료 통지 뒤 후속 업데이트 접수 실패는 로그만 남긴다(원래도 결과 코드 로그, 다음 발행이 다시 접수; 연결 실패만 새 경로). `SampleWorldSeeder`가 Content 예약 목록 GET에 실패하면 빈 집합으로 넘어가 ensure를 건너뛰고, 프로세스 재기동(다음 `ApplicationReadyEvent`) 전까지 재시도하지 않는다 — 장르·확장 시더의 리소스/외부 읽기 실패와 같은 수준이다.

---

## 9. 내부 HTTP API 계약

공통: 내부 경로 공개 nginx 미등록. 자격 없으면 401. 본문·필드는 **기존 DTO 이름 유지**.

### 9.1 Content → World

Content→World 포트는 `/internal/v1/content-port/**` 접두사다(운영 `/internal/v1/world-studios`·카드카테고리와 분리, P3-2a).

포트 `WorldStudioClient`·`PublicWorldClient`·`ManuscriptBuildClient`와 1:1. **P3-2b:** Content `HttpWorldStudioClient`·`HttpPublicWorldClient`·`HttpManuscriptBuildClient`가 World에 연다(`CONTENT_WORLD_SERVICE_TOKEN`). 엔티티·`Optional`·`Array<Any>` 없음.

| Method | Path | 요청 | 응답 | 포트 메서드 |
|---|---|---|---|---|
| GET | `/internal/v1/content-port/world-studios/{id}/owner-subject` | — | `{ownerSubject}` 또는 404 | `WorldStudioClient.ownerSubject` |
| GET | `/internal/v1/content-port/genre-world-counts` | — | `Map<code,Int>` | `WorldStudioClient.worldCounts` |
| GET | `/internal/v1/content-port/world-studios` | `subject` | `List<WorldStudioSummaryResponse>` | `list` |
| POST | `/internal/v1/content-port/world-studios` | `subject` + `CreateWorldRequest` | `WorldDraftResponse` | `create` |
| PUT | `/internal/v1/content-port/world-studios/{id}/draft` | `subject` + `EditWorldDraftRequest`·`summary?` | `WorldDraftResponse` | `edit` |
| DELETE | `/internal/v1/content-port/world-studios/{id}` | `subject`, query `linked` | 204 | `delete` |
| GET | `/internal/v1/content-port/world-studios/{id}/cards/{cardId}/exists` | `subject` | `{exists}` | `hasCard` |
| GET | `/internal/v1/content-port/world-studios/{id}/draft` | `subject`, `episode?`, `allowIncomplete?`, `summary?` (+ Content가 운영자 GET이면 `X-Operator-Reading: true`) | `WorldDraftResponse` | `draft` |
| POST | `/internal/v1/content-port/world-studios/{id}/save` | `subject` + `SaveWorldRequest` | `WorldRevisionResponse` | `save` |
| PUT | `/internal/v1/content-port/world-studios/{id}/publication` | `subject` + `PublicationRequest` | `PublicationResponse` | `publication` |
| GET | `/internal/v1/content-port/world-studios/{id}/revisions` | `subject` | `List<WorldRevisionSummaryResponse>` | `revisionSummaries` |
| GET | `/internal/v1/content-port/world-studios/{id}/revisions/{revisionId}` | `subject` | `WorldRevisionResponse` | `revision` |
| GET | `/internal/v1/content-port/world-studios/{id}/revisions/{revisionId}/summary` | `subject` | `WorldRevisionSummaryResponse` | `revisionSummary` |
| GET | `/internal/v1/content-port/world-studios/{id}/cover` | `subject?`, `size?` | `WorldCoverImage` | `read` |
| GET | `/internal/v1/content-port/storage-items` | `owner` | `List<StorageItem>` | `WorldStudioClient.storageItems` |
| GET | `/internal/v1/content-port/public-worlds/search-entries` | — | `List<PublicWorldSearchEntry>` | `PublicWorldClient.searchEntries` |
| GET | `/internal/v1/content-port/public-worlds` | `genre?`·`q?`·`page?`·`size?`·`withRelations?` | `PublicWorldPageResponse` | `list` |
| GET | `/internal/v1/content-port/public-worlds/cards` | `q?`·`page?`·`size?` | `PublicWorldCardSearchResponse` | `cards` |
| GET | `/internal/v1/content-port/public-worlds/{id}` | `withRelations?` | `PublicWorldResponse` | `detail` |
| GET | `/internal/v1/content-port/works/{workId}/reader-cards` | `worldId`, `upto`, `withRelations?` | `ReaderWorldCardsResponse` | `readerCards` |
| GET | `/internal/v1/content-port/works/{workId}/reader-card-list` | `worldId`, `upto` | `ReaderWorldCardListResponse` | `readerCardList` |
| GET | `/internal/v1/content-port/public-worlds/{id}/relationships` | `upto`, `card` | `PublicWorldRelationshipsResponse` | `readerRelationships` |
| GET | `/internal/v1/content-port/works/{workId}/inherited-world` | `worldId`, `upto` | `InheritedWorldResponse` | `inheritedWorld` |
| GET | `/internal/v1/content-port/works/{workId}/inherited-source` | `worldId`, `upto` | `InheritedSource` | `inheritedSource` |
| GET | `/internal/v1/content-port/public-worlds/{id}/card-images/{imageId}` | `upto` | `WorldCoverImage` | `readerCardImage` |
| GET | `/internal/v1/content-port/world-studios/{id}/hidden-card-titles` | `upto` | `List<String>` | `hiddenCardTitles` |
| POST | `/internal/v1/content-port/manuscript-build/{id}/matches` | `owner` + `ManuscriptBuildRequest` | `{matches}` | `ManuscriptBuildClient.matches` |
| GET | `/internal/v1/content-port/manuscript-build/{id}/status` | `owner` | `ManuscriptBuildResponse?` | `status` |
| POST | `/internal/v1/content-port/manuscript-build/require-enabled` | — | 204 / 503 | `requireEnabled` |
| POST | `/internal/v1/content-port/manuscript-build/{id}/fail-queued` | `owner`, `code` | 204 | `failQueued` |
| POST | `/internal/v1/content-port/manuscript-build/{id}/prepare` | `workId`,`owner`,`ManuscriptBuildRequest`,`ManuscriptBuildInput` | 204 | `prepare` |
| POST | `/internal/v1/content-port/manuscript-build/{id}/prepare-update` | 동일 | 204 | `prepareUpdate` |
| GET | `/internal/v1/content-port/manuscript-build/world-prep` | `work`,`world` | `{open,reflectedVersions,failedUpdateVersions}` | `worldPrep` |
| GET | `/internal/v1/content-port/manuscript-build/{id}/prep-snapshot` | `work`,`owner` | `{versions,expiredLease}?` | `frozenVersions`·`hasExpiredLease` |
| POST | `/internal/v1/content-port/manuscript-build/{id}/requeue` | — | 204 / 409 | `requeueSnapshot` |
| GET | `/internal/v1/content-port/manuscript-build/request-key` | `work`,`key` | `{exists}` | `requestKeyExists` |
| GET | `/internal/v1/content-port/manuscript-build/prep-jobs` | `status?`,`page`,`size` | `{ids,total}` | `prepJobIds` |
| POST | `/internal/v1/content-port/manuscript-build/load-review` | `{workWorldStudioId?,failed[]}` | `{required}` | `requiresLoadReview` |
| POST | `/internal/v1/content-port/world-studios/{id}/analyses` | `subject` + `InitialWorldAnalysisRequest` | `InitialWorldAnalysisRead` | `WorldStudioClient.analyzeInitialWorld` |
| GET | `/internal/v1/content-port/world-studios/{id}/analyses` | `subject` | `List<InitialWorldAnalysisResponse>` | `listInitialWorldAnalyses` |
| GET | `/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}` | `subject` | `InitialWorldAnalysisRead` | `getInitialWorldAnalysis` |
| GET | `/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/candidates` | `subject` | `List<InitialWorldStoredCandidate>` | `initialWorldAnalysisCandidates` |
| POST | `/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/candidates/{candidateId}/decisions` | `subject` + `InitialWorldDecisionRequest` | `InitialWorldDecisionRecord` | `decideInitialWorldCandidate` |
| POST | `/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/applications` | `subject` + `InitialWorldApplicationRequest` | `InitialWorldApplicationResponse` | `applyInitialWorldAnalysis` |
| GET | `/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/applications/{applicationId}` | `subject` | `InitialWorldApplicationResponse` | `getInitialWorldApplication` |
| POST | `/internal/v1/content-port/world-studios/{id}/sample-manual-choice` | — | 204 | `rememberSampleManualChoice` |
| * | `/internal/v1/ai/manuscript-build/{id}/**` | 현 `ManuscriptBuildController`와 동일 | 동일 | AI 콜백(P3-2b) |
| * | 옛 설정집(P3-3, 아래 표) | `LegacyWorldContext`(Content가 만든 회차·Fork 문맥) | 현 `WorldService` 계약 | `LegacyWorldClient` |

옛 설정집 포트(`LegacyWorldClient`·`HttpLegacyWorldClient`, 접두 `/internal/v1/content-port`). 범위 회차가 문맥 `episodeIds`에 없으면 409, `@Version` 충돌도 409다.

| Method | Path | 포트 메서드 |
|---|---|---|
| PUT | `/works/{id}/world/ensure` | `ensure`(작품 id = 설정집 id, 멱등) |
| DELETE | `/works/{id}/world` | `deleteIfOrphan`(작품 생성 보상) |
| POST | `/works/{id}/world/read`·`/public-read`·`/history`·`/following-settings` | 읽기 |
| PUT | `/works/{id}/settings/{sid}/draft` | `saveDraft` |
| POST | `/works/{id}/settings/{sid}/commit`·`/revert` | `commit`·`revert` |
| POST | `/works/{id}/world/apply-source-change` | `applySourceChange`(버전 id = 원작 변경 id라 재시도해도 한 번만 반영) |
| POST | `/works/{id}/world/snapshot`·`/source-snapshots` | 체크포인트 스냅숏 |
| POST·GET | `/works/{id}/world/checkpoints[/{checkpointId}]` | 체크포인트 |
| POST | `/setting-versions/read` | `readVersions` |
| GET | `/worlds/{worldId}/settings/{logicalId}/exists` | `hasDocument`(첨부) |
| POST | `/episodes/visibility-references` | `referencedEpisodes`(회차 id 목록 → 설정 공개 범위가 가리키는 id 집합, 순서 후보·삭제가 한 번에 묻는다) |
| GET | `/legacy-storage-items` | `storageItems` |

`is-following` 포트는 없다(Content `fork_world_reference.reference_status`로 판정). 옛 설정집 샘플은 Flyway가 아니라 world-service `LegacySampleSeeder`가 넣는다: 기동 후 Content `GET /internal/v1/world-port/sample-world-reservations`(Content V16 예약)가 비면 건너뛰고, 있으면 `legacy-sample-world.sql`을 한 TX로 실행한다(같은 id가 있으면 아무것도 안 함).

예시 `WorldDraftResponse`(필드 축소 없음, 일부):

```json
{
  "worldId": "…",
  "draftRevision": 1,
  "currentRevisionId": null,
  "name": "…",
  "description": "",
  "cards": [],
  "relationships": [],
  "relationshipStatus": "current",
  "visibility": "private",
  "linkedWorkId": null
}
```

예시 오류: `{"code":"WORLD_LINKED","detail":"…"}` 409.

### 9.2 World → Content

접두 `/internal/v1/world-port/**`. 인증: `X-World-Service-Token` = `WORLD_SERVICE_TOKEN`(32자 미만·불일치 403). 컨트롤러 `WorldPortController`가 Local 위임을 그대로 호출. 공개 nginx 미등록.

| Method | Path | 요청 | 응답 | 포트 메서드 |
|---|---|---|---|---|
| POST | `/internal/v1/world-port/works/{workId}/world-link` | query `owner` + `{worldId?}` | `WorkWorldLinkResponse` | `WorkLinkClient.link` |
| GET | `/internal/v1/world-port/works/{workId}/world-link` | `owner` | `{worldId?}` | `linkedWorldId` |
| GET | `/internal/v1/world-port/world-links` | `worldIds` | `Map<UUID,String>` | `WorkLinkClient.linkedWorkIds` |
| GET | `/internal/v1/world-port/works/{id}/access` | `memberId?`(없으면 get, 있으면 own) | `WorkAccessResult` | `WorkAccessClient.get`/`own` |
| GET | `/internal/v1/world-port/works/{workId}/world-studio-id` | — | `{worldId?}` | `worldStudioId` |
| POST | `/internal/v1/world-port/works/{workId}/sample-world-link` | `{worldId}` | 204 | `recordSampleWorldLink` |
| GET | `/internal/v1/world-port/sample-world-reservations` | — | `List<{worldId,workId,ownerId}>` | `sampleWorldReservations` |
| GET | `/internal/v1/world-port/works/last-published` | `ids` | `Map<String,Int>` | `lastPublishedOfPublicWorks` |
| GET | `/internal/v1/world-port/works/{id}/published-episodes` | — | `PublishedEpisodeListResponse` | `publishedEpisodes` |
| GET | `/internal/v1/world-port/works/{id}/episodes` | `owner`, `summary?` | `EpisodeListResponse` | `list` |
| GET | `/internal/v1/world-port/genres/{code}/active` | — | `{active}` | `existsByCodeAndActiveTrue` |
| GET | `/internal/v1/world-port/works/{workId}/episode-ids` | — | `Map<Int,String>` | `episodeIds` |
| GET | `/internal/v1/world-port/works/{workId}/published-build-episodes` | — | `List<PublishedBuildEpisode>` | `publishedBuildEpisodes` |
| POST | `/internal/v1/world-port/works/{workId}/replacement-versions` | `Map<Int,String>` selected | `Map<Int,String>` | `replacementContentVersions` |
| GET | `/internal/v1/world-port/works/{workId}/manuscript-build-sources` | query `owner` | `List<PublishedBuildEpisode>` (저장본 한 트랜잭션) | `WorkAccessClient.manuscriptBuildSources` |
| GET | `/internal/v1/world-port/works/{workId}/legacy-setting-revision` | query `owner` | `{revision}` | `legacySettingRevision` |
| GET | `/internal/v1/world-port/works/with-cover` | `ids` | `Set<String>` | `worksWithCover` |
| POST | `/internal/v1/world-port/events` | `ContentEventRequest`(`idempotencyKey` 포함) | 202 새 저장·200 같은 키(`ContentEventResponse`) | `EventClient.save` |
| POST | `/internal/v1/world-port/manuscript-build/continue-update` | `{jobId,jobVersion,workId,worldId,owner}` | 204 | `WorkAccessClient.continueManuscriptBuildUpdate` |

예시 event:

```json
{
  "idempotencyKey": "world-restriction:<worldId>:<restricted|unrestricted>:<ms>",
  "type": "content.operator.world-restricted",
  "recipientMemberId": "…",
  "resourceType": "world",
  "resourceId": "…",
  "detailTitle": "세계관 이름"
}
```

운영→World: 현 Content `InternalWorldStudioController`·`InternalCardCategoryController` 경로를 World로 이전(`X-Operations-Service-Token`).

---

## 10. 호출 지점 → 엔드포인트 매핑(압축)

| 현재 호출 | → |
|---|---|
| `WorldStudioService.draft/create/edit/delete/hasCard/publication/…` | Content→World draft/CRUD/exists |
| `PublicWorldService.*` | Content→World public/reader/inherited/hidden/search-entries |
| `WorkWorldService.linkedWorkIds` (World 쪽) | World→Content world-links |
| `WorkAccessService` / `WorkRepository` in world | World→Content access/publication-basis |
| `ContentEventOutboxRepository` in InternalWorld | World→Content events |
| `GenreService.worldCounts` | Content→World genre-world-counts |
| `ManuscriptBuildService` + AI callback | World 소유; AI URL World |
| MCP world_* tools | Content MCP → 위 World API |
| `CardAttachmentService.hasCard` | Content→World exists |

---

## 11. 이관 순서 (PR 단위, 각 PR 단독 CI)

### 2단계 — 포트(인터페이스) 분리 (같은 프로세스, HTTP 없이 가능하면 인터페이스만)

| PR | 내용 | 병렬 |
|---|---|---|
| P2-1 ✅ | Content 측 `ai.storyfork.content.worldclient`: `WorldStudioClient`·`PublicWorldClient`·`ManuscriptBuildClient`(각 `Local*` 위임). 호출부를 인터페이스로 전환. `ManuscriptBuildClient`는 `WorkWorldService→LocalWorldStudioClient→ManuscriptBuildService→WorkWorldService` 생성자 순환을 끊기 위해 Studio와 분리 | — |
| P2-2 ✅ | World 측 `ai.storyfork.content.world.client`: `WorkLinkClient`·`WorkAccessClient`·`EventClient`(각 `Local*` = 현 WorkWorld·Access·Outbox) | P2-1과 **병렬 가능**(파일 집합: world/* vs work/serial/…) |
| P2-3 ✅ | MCP `WorldStudioMcpTools`가 `WorldStudioClient`·`PublicWorldClient`만 사용(동작 동일). 초기 분석·옛 설정집 MCP는 서비스 직호출로 남김 | P2-1 이후 |
| P2-4 | 경계 테스트 `WorldPortBoundaryTest`: main 소스 `import` 검사로 포트 고정(fake client 대신) | P2-1·2 이후 |

### 3단계 — 프로세스·코드 이관

#### 3단계 실행 순서 보정

P3-0(이 PR: 포트 DTO·Content 내부 API·멱등) → P3-2a(world-service에 WorldStudio 코드 복사, 트래픽 없음) → P3-2b(전환: Content 포트 구현 HTTP, nginx·AI 콜백·운영 호출 전환, Content의 WorldStudio 코드·EMF 삭제. **P3-4·P3-5·P3-6을 여기에 포함**) → P3-3(옛 설정집 같은 방식) → P3-7(Content 잔여 world 코드·허용 목록 정리).

이유: 세계관 코드를 옮기는 순간 포트가 HTTP여야 하고, 원고 구축·AI 콜백·MCP 위임은 같은 전환에서 함께 바뀌어야 한다.

| PR | 내용 | 병렬 |
|---|---|---|
| P3-0 ✅ | 포트 메서드 DTO화·Content 회차 읽기 이전·Event 멱등·`/internal/v1/world-port/**`·계약 §9/§11 갱신 | — |
| P3-1 ✅ | `backend/world-service` 스켈레톤·포트·Flyway worldstudio 기동·Health | — |
| P3-2a ✅ | WorldStudio 도메인·Neo4j 코드를 world-service에 복사 | P3-1 후 |
| P3-2b ✅ | 전환: Content 포트 HTTP, nginx·AI 콜백·운영→World·MCP 위임·Content WorldStudio 코드·EMF 삭제·D7 CAS·미완료 알림 재개·Flyway worldstudio 이관·시스템 시나리오 복원 | P3-2a 후 |
| P3-3 ✅ | 옛 `world` leaf·`WorldService`·체크포인트 이관. works 하위 경로는 Content가 World 내부 API로 프록시. SQL은 `worldlegacy`·`world_legacy_schema_history`(재적재 승인). 쓰기 순서 표는 아래 | — |
| P3-7 ✅ | Content 잔여 world 코드·허용 목록 정리. 테스트 이동 마무리 | 마지막 |

### P3-3 쓰기 순서 (Content 트랜잭션·잠금 안에서는 World HTTP 금지)

| 흐름 | 방식 | 순서 |
|---|---|---|
| 작품 생성 | (a) World 먼저 + 보상 | World `ensure`(id=작품 id, 멱등) → Content 커밋·응답 조립 → Content 실패 시 World `deleteIfOrphan`(보상 실패는 원래 예외에 `addSuppressed`·경고 로그) |
| 설정 초안/확정/복원 | (a) 회차 확보 → World → 효과 | Fork면 TX 밖 World `read`로 범위 회차를 모음 → Content 짧은 TX로 Fork 회차 행 확보 → World 쓰기(새 설정 id·버전 id는 설정집 revision으로 정해 재시도가 같은 행에 수렴) → Content 효과(`work_world_history`·fork revision). World 실패 시 이번 요청이 만든 회차만 삭제(실패는 로그·`addSuppressed`), 효과 실패면 회차는 남긴다 |
| Fork 생성 | (b) Content 커밋 중심 | 잠금 밖 World `history` 읽기 → Content TX1·TX2 각각 잠금 안에서 기준 회차·권한을 다시 확인(경합은 409) → Fork·체크포인트 저장 |
| Fork 원작 변경 반영 | (a) World 먼저, 보상 없음 | 잠금 밖 World `applySourceChange`(결정적 버전 id) → 반영이면 `snapshot` → Content TX에서 잠금 후 이전 결정을 다시 읽어 이미 `apply`면 409 → 결정·체크포인트 커밋. 결정 행은 불변(트리거)이라 지워서 되돌리지 않고, Content 실패 뒤 재시도는 World에서 같은 버전으로 수렴한다 |
| 회차 버전 저장 | World 호출 없음 | Content 한 TX에서 잠금 → 초안 갱신 → 버전 행 저장. 버전의 `work_world_history_id`는 Content 정본(최신 연결 이력)에서 읽는다. 버전 저장이 실패하면 초안도 함께 되돌린다 |
| 제안 생성·수락, 원고 가져오기, 첨부 | World 읽기 먼저 | 문맥·설정을 TX 밖에서 읽어 TX 안으로 넘긴다(`ContextService.worldSettings`, 첨부는 컨트롤러가 미리 확인한 문서). 원고 가져오기 실패의 회차 정리는 TX 롤백으로 하고 World를 부르지 않는다 |

World를 부르는 Content 진입점(회차 삭제·순서 후보, 작품 생성, Fork 생성·원작 변경 반영, 문맥 읽기, 제안 수락, 계획 생성·수정)은 `Propagation.NEVER`다. 호출부 TX가 있으면 예외로 거절하므로 Content TX·행 잠금 안에서 World HTTP가 나갈 수 없다(예외 없음).
`SUPPORTS`로 호출부 TX에 참여하면 잠금을 쥔 채 HTTP를 기다리고, `NOT_SUPPORTED`로 멈추면 멈춘 TX의 작품 행 잠금을 새 TX가 기다려 교착한다(CI Content 통합 테스트 고착 원인).

#### P3-3 재적재 명령

Content·World DB 분리(#71) 뒤 기존 로컬 데이터는 옮기지 않는다. 볼륨 전체가 아니라 `storyfork_content`·`storyfork_world` DB만 다시 만들고(Core·운영·AI·Langfuse DB 보존), 같은 id를 담는 Neo4j·Elasticsearch 볼륨은 비운다. 로컬:

```bash
docker compose --env-file .env stop content-service world-service
docker compose --env-file .env exec postgres sh -c \
  'psql -U "$POSTGRES_USER" -d postgres -v ON_ERROR_STOP=1 \
     -c "DROP DATABASE IF EXISTS storyfork_content WITH (FORCE)" \
     -c "CREATE DATABASE storyfork_content" \
     -c "DROP DATABASE IF EXISTS storyfork_world WITH (FORCE)" \
     -c "CREATE DATABASE storyfork_world"'
docker compose --env-file .env stop neo4j elasticsearch
docker compose --env-file .env rm -f neo4j elasticsearch
docker volume rm storyfork-local_worldstudio-neo4j storyfork-local_manuscript-index
docker compose --env-file .env up -d --build --wait
```

로컬은 `storyfork_content`·`storyfork_world`를 다시 만든다. 시연은 `WORLD_DATABASE_URL`을 두고 백업·중단 시간 확인과 별도 승인 뒤 Content·World 소유 객체만 비운다(Core·운영 표 보존, Neo4j·색인 정리, Content → World 재기동). 명령 전문은 [infrastructure README](../../infrastructure/README.md#p3-3-옛-설정집-이관-후-db-재적재로컬시연)다. 기동 시 world-service Flyway가 `storyfork_world`에 이력을 적용하고 시더가 샘플을 넣는다.

병합은 매번 사용자 확인. push/PR은 코디네이터.

---

## 12. 확정된 답 (2026-12-11 사용자 결정)

| # | 질문 | 결정 |
|---|---|---|
| 1 | 포트·Compose 이름 | 8083, `world-service`(골격 PR) |
| 2 | 옛 설정집 SQL 이력 | `db/migration/world` SQL을 world-service로 **옮기고 새 이력 표**로 적용한다(P3-3). Content 이력에서 빠지므로 그 이관 시 개발·시연 DB는 **다시 적재(데이터 폐기 승인)**. baseline·repair 없음. **WorldStudio**는 같은 `world_studio_schema_history`를 world-service가 이어받아 추가 버전만 적용하므로 **기존 Mac/시연 DB 재적재는 필요 없다**(새 빈 DB만 world-service가 V1부터 적용). |
| 3 | 작품 하위 옛 설정집 경로 | **Content가 받아 world-service 내부 API로 프록시**(Nginx `/api/v1/works`는 그대로 Content) |
| 4 | 카드 첨부 경로 | Nginx에서 `/api/v1/world-studios/{id}/cards/{cardId}/attachments`만 **Content로 예외 location**(D10) |
| 5 | MinIO·모더레이션 | world-service가 **직접**(Content와 같은 S3 SDK·클라이언트 모양 복제, 새 의존성 없음) |
| 6 | Core 닉네임 | world-service → Core **직행** |
| 7 | AI 원고 구축 콜백 | world-service로 바로(D5). AI는 주소 env만 바꾼다 |
| 8 | 제한 변경 알림 저장 실패 | **제한도 롤백**(현행 단일 Tx 결과 유지: World 제한 반영 → Content events 실패 시 World가 되돌리고 오류) |
| 9 | 작품 생성 시 옛 설정집 행 | **계속 생성**(동작 보존, Content→World 내부 API) |
| 10 | 운영→World | 이관 PR에서 운영 서비스가 world-service 내부 API를 **바로 호출**(Content 임시 프록시 없음) |

**D9 (CodeRabbit 지적 반영):** 호출 서비스마다 **전용** 토큰. Content→World는 새 `CONTENT_WORLD_SERVICE_TOKEN`(`X-Content-Service-Token`)이고 Core용 `CONTENT_CORE_AUTH_TOKEN`을 World에 주지 않는다(주면 World가 Core 크레딧 API를 부를 수 있다). World→Core·Content는 `WORLD_SERVICE_TOKEN`(`X-World-Service-Token`, Core는 verify·닉네임만 허용·크레딧 제외). 운영은 기존 `X-Operations-Service-Token`, AI 콜백은 기존 `X-Internal-Token`.

---

## 13. 검증

P3-2b 브랜치: Content·World `unitTest`, ops `ContentManagement*`·`ApplicationProperties*`, `infrastructure/ci`·`infrastructure/tests` Python unittest, `git diff --check origin/develop...HEAD`. 통합·Docker는 CI.
