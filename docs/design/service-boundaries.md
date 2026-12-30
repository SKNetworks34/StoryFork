# STORYFORK 5개 백엔드 서비스 책임·실행 구조

[메인 README](../../README.md) · [문서 목록](../README.md)

DEC-41에 따라 백엔드는 Core·Content·World·운영·AI로 나뉜다. WorldStudio(P3-2b)·옛 설정집(P3-3)은 world-service다([DEC-65](decisions.md)). 각 서비스는 자기 정본과 DB·Flyway 이력만 소유하고, 다른 서비스의 데이터는 내부 HTTP·RabbitMQ 사건으로만 요청한다.
이관 세부는 [이관·서비스 연동 계약](content-service-migration-contract.md)을 따른다.

## 한눈에 보기

| 서비스 | 앱·포트 | 담당 업무 | 소유 정본·DB |
|---|---|---|---|
| Core | `backend/core-service`, Kotlin·Spring Boot, 8080 | 회원·인증·세션·크레딧·정산·회원 알림함·수신 설정·전달(SSE·Android 푸시) | 회원·인증·세션·크레딧 원장·사용자 알림. DB `storyfork_core` |
| Content | `backend/content-service`, Kotlin·Spring Boot, 8081 | 작품·회차·원고·플롯·버전·체크포인트·Fork·발행·독서·검색·랭킹·큐레이션·댓글·작품 피드백·수정 제안·콘텐츠 파일, Content MCP(세계관 도구는 World HTTP 위임) | 콘텐츠·소유권·이용 조건·발행 상태·버전·독서 기록·댓글·제보·제안 반영 결과·파일 참조·`work.world_studio_id` 연결 정본. DB `storyfork_content` |
| World | `backend/world-service`, 8083 | WorldStudio·관계(Neo4j)·공개 세계관·카드 카테고리·원고 구축·옛 설정집(`world`·`setting_*`·`world_checkpoint`, `world_legacy_schema_history`) | 세계관·설정 카드·관계·옛 설정집. DB `storyfork_world` — [계약](world-service-extraction-contract.md)·[DEC-71](decisions.md) |
| 운영 | `backend/operations-service`, Kotlin·Spring Boot, 8082 | 고객지원·공지·이벤트·권리/유해 신고·소명·운영 판단·운영 권한·감사(관리자 활동)·작업 감시·LLMOps | 문의·답변·공지·이벤트·신고 사건·운영 판단·조치 요청/결과·감사·관측 기록. DB `storyfork_operation` |
| AI | `backend/ai-service`, Python·FastAPI, 8000(집필 채팅 SSE 외 내부 전용) | 집필·추출·시뮬레이션·검토·심의·이미지 생성·댓글 분류 등 요청된 모델 실행 | 실행 상태만(대화 체크포인트 DB `storyfork_ai`). 콘텐츠·회원·정산·운영 판단 정본은 바꾸지 않음 |

- 클라이언트는 Frontend(`web`)와 모바일 앱(`mobile/`, Android·iOS)이다. 모바일은 웹을 WebView로 보이고 알림과 하단 탭만 앱이 맡는다([#943](https://github.com/SKNETWORKS-FAMILY-AICAMP/SKN34-FINAL-4TEAM/issues/943)).
- 역할마다 AI 서버를 만들지 않고, 검색·파일·랭킹마다 별도 서버를 두지 않는다. 작품 검색·실시간 랭킹은 Content 안에 있다.

## 통신 구조

```mermaid
flowchart TB
    Client["Web · 모바일 WebView"] --> Nginx["단일 공개 진입점<br/>nginx · Vite 프록시"]
    Nginx -->|"/api/v1/works 등"| Content
    Nginx -->|"world-studios · public/world-studios<br/>public/card-categories"| World["World"]
    Nginx -->|"/api/v1/operations/... 공개 경로"| Ops["운영"]
    Nginx -->|"집필 채팅 SSE(DEC-73)"| AI
    Nginx -->|"나머지 /api"| Core
    Content -->|"worldclient<br/>CONTENT_WORLD_SERVICE_TOKEN"| World
    World -->|"world-port<br/>WORLD_SERVICE_TOKEN"| Content
    Content -->|"auth/verify · 닉네임 · 크레딧<br/>CONTENT_CORE_AUTH_TOKEN"| Core
    World -->|"auth/verify · 닉네임"| Core
    Content -->|"생성·검토·작업 접수<br/>INTERNAL_TOKEN"| AI
    Ops -->|"회원 제한 · 크레딧<br/>OPERATIONS_SERVICE_TOKEN"| Core
    Ops -->|"콘텐츠 제한 · 조회<br/>OPERATIONS_SERVICE_TOKEN"| Content
    Ops -->|"세계관·카드카테고리<br/>OPERATIONS_SERVICE_TOKEN"| World
    Ops -->|"평가 · 정기 작업 · 프롬프트<br/>INTERNAL_TOKEN"| AI
    Core -->|"Health"| AI
    AI -->|"채팅 verify · 크레딧<br/>AI_SERVICE_TOKEN"| Core
    AI -->|"채팅 권한·실행 본문<br/>INTERNAL_TOKEN + 사용자 Bearer"| Content
    AI -->|"/mcp, 사용자 Bearer"| Content
    AI -->|"원고 구축 콜백<br/>INTERNAL_TOKEN"| World
    AI -->|"/mcp 세계관 도구, 사용자 Bearer"| World
    AI -->|"전처리 진행 등<br/>INTERNAL_TOKEN"| Content
    AI -->|"작업 결과<br/>INTERNAL_TOKEN"| Ops
    Content -. "content.* 사건" .-> MQ[("RabbitMQ<br/>storyfork.events")]
    Ops -. "operations.alert.raised" .-> MQ
    MQ -. "소비" .-> Core
```

### 내부 호출과 자격

모든 서비스 간 호출은 동기 HTTP다. 내부 endpoint는 공개 프록시에 등록하지 않으며, 자격이 비어 있으면 호출을 거절한다.

| 호출 | 헤더 · 환경 변수 | 경로 | timeout(기본) |
|---|---|---|---|
| Content → Core | `X-Content-Service-Token` = `CONTENT_CORE_AUTH_TOKEN` | `POST /internal/v1/auth/verify`(사용자 Bearer 함께), `/members/nicknames`, `/auth/verify-scheduled-member`, `/credits/reservations{,/settle,/release}`, `/ai-rate-limit/acquire` | 연결 1s · 읽기 3s |
| 운영 → Core | `X-Operations-Service-Token` = `OPERATIONS_SERVICE_TOKEN` | 위 verify·닉네임과 `/internal/v1/members/**`(목록·통계·제한·관리자), `/credits/members/**`·`/credits/balances` | — |
| 운영 → Content | `X-Operations-Service-Token` | `/internal/v1/**`(작품·회차 제한, 댓글 숨김, 장르, 제보, 통계·퍼널, 전처리 재시도 등) | — |
| Content → World | `X-Content-Service-Token` = `CONTENT_WORLD_SERVICE_TOKEN` | `/internal/v1/content-port/**` | 연결 1s · 읽기 3s(일부 12s·75s) |
| World → Content | `X-World-Service-Token` = `WORLD_SERVICE_TOKEN` | `/internal/v1/world-port/**` | — |
| 운영 → World | `X-Operations-Service-Token` | `/internal/v1/world-studios/**`, `/internal/v1/card-categories/**` | `OPERATIONS_WORLD_BASE_URL` |
| Content → AI | `X-Internal-Token` = `INTERNAL_TOKEN` | AI `/internal/v1/**`(Health 제외 전부) | 연결 1s · 읽기 12s, 생성 75s |
| 운영 → AI | `X-Internal-Token` | `/internal/v1/evaluations{,/leak-check}`, `/jobs`, `/optimizations`, `/prompts/default-models` | — |
| AI → World | `X-Internal-Token` | `/internal/v1/ai/manuscript-build/**` | 원고 구축 콜백 |
| AI → Content | `X-Internal-Token` | `/internal/v1/ai/**`(이미지 등), `/internal/v1/preprocessing-jobs/*/progress`, Q&A 검색 | — |
| AI → Core(집필 채팅) | `X-AI-Service-Token` = `AI_SERVICE_TOKEN` | `POST /internal/v1/auth/verify`(사용자 Bearer 함께), `/credits/reservations{,/settle,/release}`만 | 연결 1s · 읽기 3s |
| AI → Content(집필 채팅) | `X-Internal-Token` + `Authorization`(사용자 Bearer), 둘 다 필수 | `POST /internal/v1/chat/works/{id}/sessions/{threadId}/messages` | 연결 1s · 읽기 30s |
| AI → Content MCP | `Authorization`(AI를 부른 사용자 Bearer) | `/mcp`(DEC-49, [계약](content-mcp-contract.md)) | 20s |
| AI → World MCP | `Authorization`(AI를 부른 사용자 Bearer) | `/mcp` 세계관 도구(DEC-72, [계약](world-service-extraction-contract.md#world-mcp-도구--dec-72)) | 20s |
| AI 워커 → 운영 | `X-Internal-Token` | `/internal/v1/jobs/**` | — |
| Core → AI | 없음 | `GET /internal/v1/health` | 연결 1s · 읽기 12s |

### 공개 라우팅

nginx(`frontend/nginx.conf`)와 Vite 개발 프록시가 같은 규칙으로 보낸다. 각 경로는 exact와 하위 경로를 함께 보낸다.

| 대상 | 경로 |
|---|---|
| Content :8081 | `/api/v1/works`, `/api/v1/public/works`, `/api/v1/image-generations`, `/api/v1/public/cover-references/`, `/api/v1/me/storage-usage`, `/api/v1/public/genres` |
| World :8083 | `/api/v1/world-studios`, `/api/v1/public/world-studios`, `/api/v1/public/card-categories` — 카드 첨부만 Content, 작품 하위 옛 설정집은 Content — [계약 §5](world-service-extraction-contract.md) |
| 운영 :8082 | `/api/v1/operations/{reports,members,admins,support,works,comments,admin/notices,public/notices,admin/events,public/events,admin/activities,dashboard,llmops,alerts,jobs,genres,credits,world-studios,card-categories,feedback-reports}` |
| AI :8000 | `/api/v1/ai/works/{id}/chat/sessions/{threadId}/messages`(POST)와 `…/messages/{index}`(PUT)만. 버퍼링 끔, 읽기 300초, 본문 22m |
| Core :8080 | 나머지 `/api`(SSE `/api/v1/me/notifications/stream` 포함) |

- 운영의 서비스 토큰 CRUD(`/api/v1/operations/{notices,events,inquiries}`)는 공개하지 않는다.
- Core를 중앙 콘텐츠 프록시로 만들거나 별도 게이트웨이를 두지 않는다.
- 브라우저는 AI·DB·모델 API를 직접 부르지 않는다. 집필 채팅 SSE만 예외다(DEC-73). 공개 URL·쿠키·CSRF·응답 계약은 유지한다.

### 집필 채팅 직접 연결 — DEC-73

브라우저 → AI → Core `verify` → 회원별 호출 제한 → Content 권한·입력 확인(실행 본문·`creditLimit`) → Core 예약 → SSE → Core 정산 또는 해제.

- 예약까지는 SSE 응답을 시작하기 전에 끝낸다. 401·403·404·409·422·429는 HTTP 상태 그대로 돌아가고, API Key 로그인은 401이다.
- 완료(`done`)한 턴은 실제 사용량으로 정산하고, 실패·끊김이면 실행을 멈춘 뒤 해제한다. 정산·해제는 연결 끊김의 취소가 닿지 않는 별도 작업이고 한 번만 닫는다.
- 끊기면 바로 취소하지 않는다. 메인·장면 에이전트에 멈춤을 요청해(LangGraph `RunControl`) 도는 노드가 끝나고 체크포인트가 남은 뒤, 다음 모델 호출·도구 앞에서 멈춘다. 그때까지 예약과 호출 제한 자리를 쥐고, 같은 회원·같은 대화의 새 요청은 Content를 부르기 전에 409다. 도는 노드는 최대 360초 기다리고 넘으면 취소한다(가장 긴 바로 집필의 다시 쓰기가 일시 장애 재시도까지 기획 101초 + 원고 241초 = 342초다).
  - 답변이 흘러나오는 도중이나 턴 저장(`finish`) 전에 나가면 그 답은 저장되지 않고 차감도 없다. 마지막 모델 호출이 막 끝났어도 같다. `finish`에 들어간 뒤에 나간 경우만 저장하고 정산한다. 그 뒤의 대화 요약은 부르지 않고 다음 턴에 합친다.
  - 이미 승인한 초안 반영(`apply`)은 끝까지 하고 정산한다. 다시 쓰기도 `apply`에서 돌아 시작한 글쓰기는 끝내고 정산하지만, 떠난 뒤에는 새 글의 후보 검수를 부르지 않고 그 단계를 `skipped`로 남긴다.
  - 메인 에이전트의 승인·입력 대기에 답한 실행이 멈추면 그 턴을 `cancelled`로 기록한다. 옛 승인 카드가 남아 다음 쓰기까지 승인하지 않게 하기 위해서다.
- 정산이나 해제가 Core 장애로 실패하면 백그라운드에서 같은 `operationKey`로 간격을 늘려 약 10분 동안 다시 부른다. 완료한 턴은 Core가 정산을 확정적으로 거절할 때(404 `RESERVATION_NOT_FOUND`, 422 `INVALID_CREDIT_REQUEST`)만 해제로 바꾸고, 409 `RESERVATION_CLOSED`면 이미 닫힌 예약이므로 멈춘다. 서버가 종료될 때는 uvicorn이 10초, 도는 노드를 20초, 해제를 10초까지 기다리고 `stop_grace_period`는 60초다.
- 한계
  - 회원별 동시 3건·분당 30건은 채팅은 AI 메모리, 동기 `/writing-ai/orchestrations`와 AI 제안은 Content 메모리에서 따로 센다. 세 경로를 함께 쓰면 합계가 한도를 넘을 수 있고, AI 프로세스가 여럿이면 프로세스마다 센다.
  - AI가 강제 종료되거나, Core가 멈춘 동안 AI까지 다시 만들어지면(배포는 web·Core를 먼저 멈추고 AI를 교체한다) 예약이 열린 채 남는다. 예약 정리 작업이 꺼져 있기 때문이다([크레딧 내부 API](credit-internal-api.md)).
  - 이미 제공사에 보낸 모델 호출은 끊긴 뒤에도 끝날 때까지 돈다. 저장되지 않은 턴이면 그 비용은 회원에게 차감하지 않는다.
  - 종료 제한 시간을 넘긴 승인 반영은 저장됐는데도 옛 승인 카드가 남을 수 있다. 다시 승인하면 같은 글이 두 번 붙는다.
  - 서버가 종료될 때 다음 간격을 기다리던 정산·해제 재시도는 다시 부르지 않는다. 그 예약은 열린 채 남는다.
  - 새 메시지 도중 나가면 그 메시지는 이력에 없고, 다음 메시지를 보낼 때까지 그 대화의 이름 변경·평가가 409다(직접 연결 전부터 있던 동작).
  - 같은 턴에서 원고 초안이 완성된 뒤 다른 단계 도중 나가면 그 초안의 승인 카드가 나오지 않는다.
  - 장면 시뮬레이션 도중 나갔다가 이어 가면 저장된 자리에서 계속되지만, 화면에는 나가기 전 장면이 보이고 그 답이 다음 멈춤에 쓰인다.
  - 서버의 턴 전체 시간 상한(옛 Content 중계 3분)은 없다. 화면이 200초에 끊으면 도는 단계까지만 하고 멈춘다.

### 비동기 작업과 알림 사건

| 수단 | 생산자 → 소비자 | 내용 |
|---|---|---|
| Celery `preprocessing` 큐 | AI API → `ai-worker` | 회차 원고 전처리. 진행은 Content 콜백, 세계관 적재는 World 콜백([DEC-50](manuscript-preprocessing-contract.md)) |
| Celery `jobs` 큐 | AI API → `ai-jobs-worker` | 회귀 평가·프롬프트 자동 개선·운영 정기 작업. 일정·실행 기록은 운영이 소유한다([계약](operations-funnel-credit-contract.md)) |
| Celery `storyfork.images` 큐 | AI API → `image-worker` | 이미지 생성. Content 작업 기록과 함께 실행한다([계약](image-generation-contract.md)) |
| RabbitMQ `storyfork.events` | Content·운영·Core outbox → Core | 알림 사건. Core가 수신자·설정·알림함·읽음·삭제·전달을 맡는다([사건 계약](../notification-event-contract.md)) |

| 사건(routing key) | 발행 | 받는 사람 |
|---|---|---|
| `content.episode.published` | Content(업무 트랜잭션 안 outbox → 스케줄 발행기) | 관심 작품으로 담은 독자(작가 제외)([독서 관리 계약](reading-management-contract.md)) |
| `content.mcp.world-changed` · `content.mcp.work-changed` | Content·World MCP 쓰기 도구(World는 `world-changed`만, world-port로 Content outbox에 기록) | 도구를 부른 작가. 대상 화면이 다시 불러온다([MCP 변경 알림 계약](mcp-change-notice-contract.md)) |
| `content.operator.{work,world}-{restricted,unrestricted}` · `content.operator.comment-{hidden,restored}` | Content(운영 요청 적용 뒤) | 작품·세계관 소유자, 댓글 작성자 |
| `operations.alert.raised` | 운영 | `llm`·`jobs` 권한 운영자 |
| `core.credit.expiring` · `core.member.withdrawal-requested` | Core outbox | 해당 회원 |

## 책임 경계

| 주제 | 규칙 |
|---|---|
| 인증·콘텐츠 인가 | Core가 회원·인증을 소유한다. Content는 보호 요청마다 Core `auth/verify`로 회원 UUID를 받고 작품 소유권·공개·회차·Fork 범위를 판단한다. 인증 캐시·재시도·fallback·JWT 서명 키 공유는 없다. Core 장애는 사용자 무효 401과 구분한다. 이미 발급된 access JWT의 즉시 세션 폐기 전파는 보장하지 않는다 |
| 작가·작성자 표시명 | 닉네임 정본은 Core다. Content는 작품·댓글 응답마다 Core 닉네임 조회로 `authorName`을 채우고 사본을 저장하지 않는다. Core에 없는 회원은 `탈퇴한 회원`, Core 실패는 503·504·502 오류로 전한다 |
| AI 작업 | 대상·기준 버전·허용 문맥·사용자 채택·저장은 Content가 맡는다. AI는 제안·사용량·실행 결과만 돌려준다. 생성과 승인·정본 반영·발행을 구분한다. 운영 목적 AI 검사·평가는 운영 소유 작업이다 |
| 크레딧 | Core만 지급·차감·복구·잔액·정산을 확정한다. 다른 서비스는 작업 ID·부담 주체·실제 결과·사용량만 전달한다. 현재 예약·정산·해제를 부르는 기능은 AI 자율 연재뿐이다([크레딧 내부 API 계약](credit-internal-api.md)). 이벤트 보상도 Core에 요청한다 |
| AI 요청 제한 | 집필 채팅은 AI가, 동기 집필 AI·AI 제안은 Content가 각각 회원별 동시 3건·분당 30건(`MemberLimiter`, 서로 따로 셈), 이미지 생성 접수는 회원별 진행 중 3건으로 제한하고 넘으면 429다(NV-03·NV-04·NV-08). Core 속도 제한·크레딧 예약을 대신하지 않는다 |
| 회원 운영 | 운영은 회원 조회·이용 제한 요청·사유·감사를 관리하고 실제 계정·세션 제한은 Core가 적용한다. 비밀번호·토큰·인증 비밀을 운영에 복제하지 않는다 |
| 콘텐츠 운영 | 신고·소명·운영 판단은 운영, 작품·회차·Fork·세계관의 실제 제한 적용/해제는 Content다. 결정 저장과 적용 성공을 구분하고, 다른 활성 제한이 있으면 무조건 복구하지 않는다 |
| 피드백 구분 | 작품의 오류·질문·제안·작가 검토는 Content, 고객지원 문의와 권리·유해 신고는 운영이다 |
| 정기 작업 | 실행·중복 방지·트랜잭션·복구는 업무 소유 서비스가 맡는다: 예약 발행·자율 연재는 Content, 크레딧 소멸·탈퇴는 Core, LLM 평가·운영 기록은 운영. 운영은 실행 현황·실패·지연·재실행 요청을 관리한다. 중앙 스케줄러는 두지 않는다 |
| AI 결과 반영 | 인물 시뮬레이션·NovelBrain은 집필실 채팅의 오케스트레이션 단계이며 결과는 작가 승인 뒤에만 Content MCP로 초안에 반영한다([인물 시뮬레이션 계약](character-simulation-contract.md)). 설정집 AI 검토는 Content가 세계관 스냅샷을 보내 지적·수정안만 받고, 작가가 승인한 수정안만 세계관 저장으로 반영한다([설정집 AI 검토 계약](world-review-contract.md)) |
| LLMOps | 운영 영역이다. self-host Langfuse를 쓰고 Spring Boot로 재구현하지 않는다. 운영 화면이 Langfuse Public API로 통합하며 Langfuse 테이블을 직접 고치지 않는다([운영 대시보드·LLMOps 계약](operations-llmops-contract.md), DEC-55) |

### 기능별 계약

| 영역 | 계약 |
|---|---|
| Content | [검색·랭킹](work-search-ranking-contract.md) · [독서 관리](reading-management-contract.md)(공개 열람·좋아요·관심 작품·독서 기록) · [회차 댓글](episode-comment-contract.md) · [제보·수정 제안](feedback-report-suggestion-contract.md) · [원고 가져오기·내보내기](manuscript-import-export-contract.md)(TXT·EPUB, 설정 첨부 파일명 수정) |
| 운영 | [회원·관리자·신고](operations-member-report-contract.md) · [고객지원 문의](operations-support-inquiry-contract.md) · [공지](operations-notice-contract.md) · [이벤트](operations-event-contract.md) · [작품 조회·제한](operations-work-contract.md) · [댓글 조회·숨김](operations-comment-contract.md) · [콘텐츠 관리 Content 내부 API](content-operator-management-contract.md)(회차 제한·공개 세계관 제한·카드 카테고리) · [관리자 활동 기록](operations-admin-activity-contract.md) |

## DB·트랜잭션·실패 경계

| 환경 | PostgreSQL 배치 |
|---|---|
| local/dev Compose | 인스턴스 하나에 `storyfork_core`·`storyfork_content`·`storyfork_world`·`storyfork_operation`·`storyfork_ai`·`langfuse` DB 분리 |
| prod | 서비스별 외부 인스턴스(`CORE_DATABASE_URL`·`CONTENT_DATABASE_URL`·`WORLD_DATABASE_URL`·`OPERATIONS_DATABASE_URL`) |
| 시연 서버 | 외부 RDS에 Core·Content·World·Operations URL을 둔다. World는 `WORLD_DATABASE_URL`(권장 `storyfork_world`) |

- 각 서비스는 자기 테이블과 Flyway migration·이력을 소유한다. WorldStudio는 World DB(`storyfork_world`)를 쓴다.
- 다른 서비스 DB를 직접 UPDATE하거나 교차 소유 JPA Entity·트랜잭션에 의존하지 않는다. HTTP 호출의 원자성을 가정하지 않는다.
- Content는 업무 leaf별 SQL을 전역 버전·`content_schema_history`로 적용한다. 초기 V1~V9는 사용자가 승인한 개발용 fresh 재작성이라 과거 Content 이력과 호환되지 않는다. Auth·첨부·독립 WorldStudio SQL 바이트와 이력은 그대로다.
- 대상·보존 범위·복구·중단 시간을 승인받기 전에는 실제 DB·volume 삭제나 자동 repair/clean을 하지 않는다.

### 서비스 간 부분 실패

운영 결정 → 제한 적용, AI 결과 → 크레딧 정산, 업무 성공 → 알림 전달은 서비스 사이에서 부분 실패할 수 있다. 안정적인 작업·사건 ID, 멱등성, 대기·실패 상태, 재시도·복구로 다룬다. `@Transactional`이 상대 서비스까지 롤백한다고 표현하지 않는다.

### 관계 저장(PostgreSQL + Neo4j)

- PostgreSQL은 원문·인물/설정/원고 버전을, Neo4j는 관계 내용의 유일 정본을 맡는다. PG에는 UUID·CAS·요청 메타데이터만 두고 관계 내용을 이중 저장하지 않는다.
- 관계는 회차별 연결로 기록·조회한다([DEC-51](worldstudio-independent-schema.md#회차별-관계--dec-51)).
- 쓰기 순서는 PG prepare → Neo4j CAS → PG finalization이며, 미완료는 원래 요청으로 재시도한다.
- 관계 이력 복원과 관계를 포함한 세계관 전체 restore는 지원하지 않는다. 확정 버전의 카드만 초안으로 되돌리는 restore는 지원한다([계약](worldstudio-independent-schema.md#현재-관계-mvp-계약--132)).
- 설정 기본 비공개와 Fork 추종·독립 규칙은 그대로다. 실제 데이터 이관과 운영 백업·복구는 범위 밖이다.

## 실행 기반

| 항목 | 방식 |
|---|---|
| Core 앱 | Auth·세션·크레딧·알림·Health. 콘텐츠 writer·migration·첨부 의존성 없음 |
| Content·운영 앱 | 각각 독립 Spring Boot main·설정·Gradle |
| AI·Frontend | 기존 앱 그대로 사용 |
| 전체 기동 | Compose가 Core Health 뒤에 Content·운영을 띄운다. native 실행은 서비스별 기본 명령 |
| 별도 Start 서버·공통 starter | 두지 않는다. 인증·DTO·DB 코드를 복제하거나 범용 프레임워크를 만들지 않는다 |
| 환경설정 | 루트 `.env` 한 곳, 공유는 루트 `.env.example`. 각 프로세스에 필요한 값만 전달한다 |
| CI/CD | 서비스별 변경 영향·계약·HTTP 시스템 검사와 이미지 게시. develop CI가 성공하면 개발 서버에 배포하고 WorldStudio schema는 world-service 시작 시 `storyfork_world`에 적용한다. 실패 시 자동 rollback·repair는 없다 |

## 미정

- 실제 DB 재초기화 대상·보존/복구 범위·중단 시간·운영 DB 권한.
- 서비스 간 timeout·재시도·보상의 공통 계약과 운영 권한 모델.
- 모바일 지원 범위와 운영 리소스 구성.
- 기존 Draft #86·#91의 제안은 자동 채택하지 않는다.

## 참고

- [개발 기능표](../feature-roadmap.md)
- [결정 기록](decisions.md#dec-41-4개-백엔드-서비스-분리)
- [현재 실행 아키텍처](../architecture.md)
- [공통 지침](../../AGENTS.md)
