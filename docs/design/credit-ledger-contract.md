# 크레딧 원장 프론트 연결 계약 (기능 32 일부)

[서비스 경계](service-boundaries.md) · [기능표](../feature-roadmap.md) · [크레딧 ERD](erd/core/credit.md) · 구현 이슈 #264, 백엔드 #258

계정 > 결제 내역(`/me/pay`, U33)이 Core 크레딧 원장 API를 읽는 범위와 응답 형태를 정한다. 백엔드 정본은 `CreditResponses.kt`다.

## 한눈에 보기

계정 > 결제 내역(`/me/pay`)이 Core 크레딧 원장을 읽어 잔액·지급분별 소멸 예정·내역을 보여 주는 범위다.

| 항목 | 내용 |
|---|---|
| 목적 | 기능 32·33 일부, 크레딧 원장·모의 충전·요금제 화면 연결 |
| 소유 서비스 | Core(`CreditResponses.kt`·`CreditPurchase*`·`Plan*`), 화면은 Frontend |
| 주요 API·큐 | `GET /api/v1/me/credits`, `GET /api/v1/me/credits/history`, `GET /api/v1/credit-products`, `POST|GET /api/v1/me/credit-purchases`, `GET /api/v1/plans`, `GET /api/v1/me/plan`, `POST /api/v1/me/plan-subscriptions` |
| 핵심 규칙 | items는 소멸이 빠른 양수 지급분 순, 내역은 최신순. 종류 `signup-trial`·`reward`·`event`·`operator`·`purchase`. 모의 결제는 주문 `paid`+PURCHASE 지급, `orderKey` 멱등. 요금제는 Free·Pro·Max(DEC-68). AI는 사용 후 차감·회원 부채(DEC-70). 로딩·실패·빈 내역 구분. `--mode mockup`은 서버를 부르지 않는다 |
| 관련 DEC | DEC-67·DEC-68·DEC-70 |
| 미구현·범위 밖 | 실제 PG·환불·구독 해지·자동 갱신, 소멸 예정 알림, 스튜디오 데모 AI 차감 |

## 범위

| 구분 | 내용 |
|---|---|
| 포함 | 보유 크레딧 합계, 지급분별 남은 양과 소멸 예정 시각, 지급·사용·소멸 내역, 모의 충전(상품 3종)·요금제(Free·Pro·Max)·결제 내역. 로딩·실패(다시 불러오기)·빈 내역 구분. 상단 계정 메뉴의 '보유 크레딧'·'크레딧 충전'(→ `/me/pay`) |
| 제외 | 스튜디오의 데모 AI 차감(`CreditUseCase`·`DemoCredits`), 실제 PG·환불·구독 해지·자동 갱신, AI 실행 연동, 소멸 예정 알림. 정책 안내 시트(U23)는 원장을 읽지 않는다. 실제 모드에서는 데모 잔액·목업·시연 문구·'다음 AI 요청 실패 시연' 체크박스를 보이지 않고 잔액은 결제 내역 화면을 보라고 안내만 한다(#732) |
| `--mode mockup` | 서버를 부르지 않는다. 데모 크레딧 잔액만 보여 주고 지급·사용·소멸 내역은 만들지 않는다. 모의 구매·요금제 구독은 메모리만. 정책 안내 시트는 기존대로 데모 잔액·목업 처리 열·실패 시연 체크박스를 보인다 |

## API (Core, 로그인 필요, 기존 nginx·Vite의 `/api` 나머지 규칙 안)

| 메서드·경로 | 응답 |
|---|---|
| `GET /api/v1/me/credits` | `{ total: number, items: [{ kind, remaining: number, expiresAt }] }` — items는 소멸이 빠른 순 |
| `GET /api/v1/me/credits/history` | `{ items: [{ type: 'grant' \| 'spend' \| 'expire' \| 'revoke', kind, amount: number, occurredAt, operation: string \| null, sources: [{ kind, amount: number }] }] }` — 최신순 |
| `GET /api/v1/credit-products` | `[{ code, priceKrw, credits }]` — 상수 상품 `credit-100`(1,000원=100)·`credit-550`(5,000원=550)·`credit-1200`(10,000원=1,200) |
| `POST /api/v1/me/credit-purchases` | body `{ productCode, orderKey }` → 주문 `{ id, productCode, priceKrw, credits, status:'paid', orderKey, createdAt }` (201). 같은 `orderKey`는 처음 결과. 같은 키가 다른 상품(구독·다른 충전)에 쓰였으면 409 `CREDIT_ORDER_KEY_CONFLICT`. 없는 상품 400 `UNKNOWN_CREDIT_PRODUCT` |
| `GET /api/v1/me/credit-purchases` | 위 주문 배열, 최신순 |
| `GET /api/v1/plans` | `[{ code, name, priceKrw, credits, mcpPerMinute, mcpPerDay }]` — Free·Pro·Max 상수 |
| `GET /api/v1/me/plan` | `{ plan, startedAt, expiresAt, mcpUsedToday }` — 없거나 만료면 `plan:'free'`, 날짜 null. `mcpUsedToday`는 오늘(KST) MCP API Key 호출 수 |
| `POST /api/v1/me/plan-subscriptions` | body `{ plan, orderKey }` → 위 현재 요금제(201). 같은 `orderKey`는 처음 결과. 같은 키가 다른 상품(충전·다른 요금제)에 쓰였으면 409 `PLAN_ORDER_KEY_CONFLICT`. 같은/하위 409 `PLAN_CHANGE_NOT_ALLOWED`, 없는 요금제 400 `UNKNOWN_PLAN` |

### 모의 결제·주문(DEC-67, #8)

- 외부 PG 없음. 버튼 확인 → 주문 `paid`와 같은 트랜잭션에서 `CreditKind.PURCHASE` 지급.
- 주문 표 `credit_order`(Flyway `V17__credit_purchase.sql`): `member_id`·`product_code`·`price_krw`·`credits`·`status`·`order_key` UNIQUE(member_id, order_key)·`created_at`. #31 구독이 재사용.
- 구매분은 만료 없음: 원장 `expires_at`이 NOT NULL이라 `CreditExpiry.never()`(9999-12-31)로 두고 기존 소멸 스케줄러가 사실상 건드리지 않는다.
- 화면은 "모의 결제 — 실제로 결제되지 않아요"를 명시하고, 상품·요금제별로 진행 중 `orderKey`를 둔다. 응답을 못 받거나 5xx면 같은 키로 재시도하고, 성공(200·201)이나 서버가 명확히 거절한 4xx(409 포함) 뒤에만 새 키를 쓴다(화면을 떠나면 키는 버려도 된다).

### 요금제(DEC-68, #31)

| 코드 | 이름 | 월 요금 | 구독 시 지급 | MCP 분당 | MCP 일 |
|---|---|---|---|---|---|
| `free` | Free | 0 | 0 | 10 | 300 |
| `pro` | Pro | 9,900원 | 1,100 | 30 | 3,000 |
| `max` | Max | 29,900원 | 3,600 | 60 | 10,000 |

- 기간 30일, 자동 갱신 없음. 만료·행 없음 → `free`. 구독 중 **상위**만 즉시 새 30일 + 요금제 크레딧(환불 없음). 같은·하위는 만료 뒤(409 `PLAN_CHANGE_NOT_ALLOWED`).
- 구독 지급 크레딧은 `PURCHASE`·만료 없음(`CreditExpiry.never()`). 주문 상품 코드 `plan-pro`·`plan-max`(표 `credit_order` 재사용).
- 요금제 정의·MCP 한도는 Core `PlanCatalog`. `PlanSubscriptionService.currentPlan(memberId, now)`이 만료를 반영해 공개한다. #12가 `POST /internal/v1/mcp-rate-limit/acquire`로 분·일 한도를 적용하고 `GET /api/v1/me/plan`에 `mcpUsedToday`를 싣는다(메모리·단일 인스턴스, KST 자정).
- 화면(`/me/pay` 위쪽 요금제 카드): 현재 요금제·만료일·오늘 MCP 호출 N/한도, 비교표, 상위만 `구독하기`(아니면 이유), 모의 결제 확인 뒤 요금제·잔액 다시 읽기.

- `kind`는 `signup-trial`·`reward`·`event`·`operator`·`purchase`이며, 화면은 각각 가입 체험·보상·이벤트·운영자 지급·구매 크레딧으로 부른다. 모르는 코드는 그대로 보인다.
- 사용처(#1016): 장부 행은 `(type, operation_key)`로 묶어 한 줄로 준다. 한 번의 사용이 여러 지급분에서 빠져도 한 줄(합계)이고 `amount`는 장부 부호 그대로(양수)다. `occurredAt`은 묶음의 가장 늦은 시각이다.
  - `operation`: `operation_key`의 첫 `:` 앞 접두사(`serial-run`·`serial-choice`·`serial-summary`·`serial-sim`·`operator-revoke`·`expire`·`debt-settle`·`writing-chat`·`image-generation`·`tag-suggestion`·`world-review`·`doc-fill`·`initial-world`·`world-preprocessing`·`manuscript-qa`, `:`가 없으면 키 전체). 지급 행은 `null`. 키 전체·게시판·회차 id·시각은 보내지 않는다.
  - `sources`: 이 줄이 지급 종류별로 얼마씩인지(금액이 큰 순). 지급 행은 자기 하나. `kind`는 하위 호환으로 `sources[0].kind`다.
  - 화면 제목은 `사용 · AI 자율 연재 · 회차 집필`(`creditOperationLabel`, 모르는 접두사는 그대로)·`지급 · 운영자 지급`·`소멸 · 운영자 지급분`·`회수 · 운영자 회수`이고, 사용 행만 작은 보조 줄로 `운영자 지급분에서 차감`(지급분이 둘 이상이면 종류별 금액)을 보인다. 관리자 크레딧 탭 내역 표는 `구분` 칸과 겹치지 않게 `내용` 칸에 앞 단어를 뺀 이름을 보인다. 작품 제목·운영자 지급 사유는 범위 밖이다.
- 시각은 오프셋이 있는 ISO 8601이고 화면은 KST로 표시한다. 응답 형식이 다르면 Zod 검증에서 거부하고 실패 화면으로 처리한다.
- 보유 크레딧과 내역은 함께 읽혀야 성공이다. 한쪽만 읽히면 어긋나 보이므로 일부만 보여 주지 않는다. 이는 둘이 나란히 보이는 결제 내역 화면의 규칙이다.
- 내역 없이 잔액만 보이는 계정 메뉴의 '보유 크레딧' 줄은 잔액만 읽는다(`GET /api/v1/me/credits` 한 번). 메뉴가 열릴 때 읽고 닫히면 요청을 취소한다. 읽는 동안은 `…`, 읽지 못하면 0으로 채우지 않고 '크레딧을 불러오지 못했어요'를 보인다(잔액 0은 `0.0`으로 보인다). 읽힌 값은 소수 첫째 자리까지 **버림**으로 항상 한 자리를 보인다(`99,921.009` → `99,921.0`, `1234` → `1,234.0`, 음수 `-20.96` → `-20.9`. 올림하면 보유량보다 커 보일 수 있다). 표시만 바꾸고 응답 값·결제 내역 화면의 숫자는 그대로다. 비로그인 메뉴에는 이 줄도 요청도 없다.

### AI 사용 후 차감·회원 부채(DEC-70, #68)

- 부채는 Flyway `V20__credit_debt.sql`의 `credit_debt(member_id PK, amount ≥ 0)`에 두고 만료되지 않는다. 지급분 `remaining`은 절대 음수가 되지 않는다.
- Core `reserve`는 사용 가능액(양수 지급분 합 − 부채 − 예약)이 0보다 클 때만 성공한다. 요청 상한보다 적어도 가진 만큼만 지급분에 잡고, 예약 행의 `amount`는 호출자가 보낸 상한 그대로다.
- `settle(actual)`은 예약 라인에서 먼저 차감하고, 모자란 분은 `credit_debt`에만 더한다. 원장 spend는 지급분별 실제 차감(take)만 기록한다(초과분을 원장에 합치면 `usedByGrant`가 잔여·소멸을 이중 차감). `/me/pay` 사용 내역 금액은 표시 전용으로 예약의 `settledAmount`(실사용 전체)를 쓰고, 예약 없는 직접 spend는 원장 합계다. `balance.total` = 양수 지급분 합 − 부채(음수 가능). `items`는 양수 지급분만이라 `/me/pay` '가장 빠른 소멸 예정'에 음수가 나오지 않는다.
- 잔액 ≤ 0이면 다음 AI `reserve`는 기존처럼 `INSUFFICIENT_CREDIT`(409). 화면 문구는 기존 `INSUFFICIENT_CREDIT` 재사용.
- 새 지급(충전·구독·운영자·가입 체험 등 모든 grant)은 같은 트랜잭션에서 부채를 먼저 갚는다: 새 지급분에서 `min(부채, 지급액)`을 `spend`(`debt-settle:<grantId>`, 화면 `사용 · 미납 크레딧 정산`)로 차감하고 부채를 줄인다. `spend`·`revoke`의 부족 판정도 부채를 뺀 사용 가능액 기준. 호출자(Content·World·AI) API·operationKey·상한·`actual.min(limit)`은 바꾸지 않는다.

## 구조

`PayView`(View) → `useAccountViewModel`(ViewModel, `credit`) → `CreditLedgerUseCase.overview()` → `CreditLedgerRepository` → `HttpCreditLedgerRepository`(Zod 검증).

`PayView` → `usePayViewModel` → `CreditPurchaseUseCase` → `CreditPurchaseRepository` → `HttpCreditPurchaseRepository`.

`PayView` → `usePayViewModel` → `PlanUseCase` → `PlanRepository` → `HttpPlanRepository`.

`AccountMenu`(View) → `useCreditBalance`(ViewModel) → `CreditLedgerUseCase.balance()` → 같은 `CreditLedgerRepository.balance()`. 메뉴의 `크레딧 충전`은 `/me/pay`.
