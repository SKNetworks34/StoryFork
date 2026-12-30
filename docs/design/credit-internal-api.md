# 크레딧 내부 API 계약 (기능 32 일부, F-CRD-01·03·05)

[서비스 경계](service-boundaries.md) · [크레딧 원장 프론트 계약](credit-ledger-contract.md) · [요구사항 F-CRD](../requirements.md#f-crd-01)

Content가 AI 작업에 크레딧을 쓸 때 부르는 Core 내부 API다. 백엔드 정본은 `InternalCreditController.kt`다.
첫 호출 기능은 AI 자율 연재다([계약](ai-serial-contract.md#크레딧-사용자-결정-langchain-미들웨어로-금액-확정-후-차감): 1 크레딧 = 1,000 토큰, AI 미들웨어가 확정한 금액으로 정산). 회원이 시작한 그 밖의 LLM 호출도 같은 요율·예약→정산으로 차감한다(#9, DEC-61 재시도는 같은 예약 누적). 시스템이 스스로 돌리는 LLM(발행 후 자동 세계관 구축·업데이트, 댓글 분석, 색인 임베딩)과 임베딩만·순수 계산은 차감하지 않는다. 화면의 비용 안내·동의 기록은 범위 밖이다(F-CRD-01, DEC-22).

### 회원 시작 AI 기능별 요청 상한(크레딧)

| operationKey 접두사 | 기능 | 상한(상수) | 비고 |
|---|---|---|---|
| `writing-chat` | 집필 AI 채팅 | 50 | SSE 턴은 AI가 예약·정산(상한은 Content가 `creditLimit`으로 정함, DEC-73), 동기 턴은 Content |
| `image-generation` | AI 이미지 생성 | 3 | 성공 시 고정 정산(토큰 미들웨어 없음) |
| `tag-suggestion` | AI 장르·태그 추천 | 5 | |
| `world-review` | 설정집 AI 검토 | 20 | |
| `doc-fill` | 인물 문서 채우기 | 10 | |
| `initial-world` | 원고로 초기 세계관 분석 | 30 | |
| `world-preprocessing` | 원고 전처리(최초 구축) | 100 | 회원 접수만 예약, progress로 정산 |
| `writing-proposal` | 이어쓰기·집필 제안 | 15 | #8 라벨표에 없는 접두사(보고) |
| `manuscript-qa` | — | — | 임베딩·검색만이라 차감 안 함 |

상한은 실측 전 `ponytail:` 상수다.

## 한눈에 보기

Content가 AI 작업에 크레딧을 쓸 때 부르는 Core 내부 API다. 예약 → 정산 또는 해제의 3단계이며 사용자 Bearer는 받지 않는다.

| 항목 | 내용 |
|---|---|
| 목적 | 크레딧 예약·정산·해제와 AI 요청 속도 제한(F-CRD-01·03·05) |
| 소유 서비스 | Core(`InternalCreditController.kt`), 호출자는 Content·World·AI(World·AI는 예약·정산·해제만) |
| 주요 API·큐 | `POST /internal/v1/ai-rate-limit/acquire`, `POST /internal/v1/credits/reservations`, `…/reservations/settle`, `…/reservations/release` |
| 핵심 규칙 | `X-Content-Service-Token`(또는 운영 서비스 토큰)만, 정확한 경로만 허용. 잔액 부족 409 `INSUFFICIENT_CREDIT`, 닫힌 예약 409 `RESERVATION_CLOSED`. AI 자율 연재는 1 크레딧 = 1,000 토큰 |
| 관련 DEC | DEC-22 |
| 미구현·범위 밖 | 화면 비용 안내·동의 기록(미정). 상한 실측 조정 |

~~~mermaid
sequenceDiagram
  participant C as Content
  participant K as Core
  C->>K: POST reservations (memberId, operationKey, amount)
  K-->>C: reserved
  alt AI 작업 성공
    C->>K: POST reservations/settle (actual)
    K-->>C: settled
  else 실패·취소
    C->>K: POST reservations/release
    K-->>C: released
  end
~~~

## 인증

- `X-Content-Service-Token`(또는 운영 서비스 토큰)만 받는다. 예외로 World(`X-World-Service-Token`)는 설정집 AI(검토·초기 분석·문서 채우기)용 예약·정산·해제 3개 경로만 받는다(`ai-rate-limit` 제외). AI(`X-AI-Service-Token`)도 집필 채팅용으로 같은 3개 경로만 받는다(DEC-73). 사용자 Bearer는 받지 않으며 대신하지도 않는다.
- 아래 정확한 경로만 Content 토큰을 허용한다. 끝 슬래시 같은 변형은 403이다.
- 회원 확인(로그인한 작가 본인인지)과 크레딧 환산은 호출한 쪽이 끝낸 값을 보낸다.

## API

| 메서드·경로 | 본문 | 성공 응답 |
|---|---|---|
| `POST /internal/v1/ai-rate-limit/acquire` | `{ memberId, tokens }` | `{ allowed: boolean, retryAfterMillis: number \| null }` |
| `POST /internal/v1/credits/reservations` | `{ memberId, operationKey, amount }` | `{ id, operationKey, status: "reserved", reservedAmount, settledAmount: null }` |
| `POST /internal/v1/credits/reservations/settle` | `{ memberId, operationKey, actual }` | 같은 형태, `status: "settled"` |
| `POST /internal/v1/credits/reservations/release` | `{ memberId, operationKey }` | 같은 형태, `status: "released"` |

- 호출 순서: 속도 제한 확인 → 예약 → AI 실행 → 성공이면 실제 사용량으로 정산, 실패·시간 초과·취소면 해제.
- 예약·정산·해제는 같은 `operationKey`로 다시 불러도 결과가 같다(아직 열린 예약의 같은 금액 재예약·같은 금액 재정산·재해제). 이미 닫힌 예약의 키로 다시 예약하면 잡아 둔 크레딧이 없으므로 409다. 응답이 불확실하면 같은 요청을 다시 보낸다.
- `acquire`에는 `operationKey`가 없어 부를 때마다 요청 1건과 토큰을 가져간다. 응답이 불확실해도 다시 보내면 한도를 한 번 더 쓴다.
- 금액은 소수 4자리까지다. 정산 금액은 0 이상 예약 상한 이하다.
- 속도 제한에 걸리면 한도를 가져가지 않으므로 예약하지 않고 `retryAfterMillis` 뒤 다시 시도한다. 한도 값은 임시다(F-CRD-05).
- 닫히지 않은 예약은 정리 작업이 차감 없이 해제한다(`app.credit.reservation-cleanup.*`, 기본 꺼짐·주기 PT1H).
  운영 메모: 켤 때 `timeout`(만료 대기)을 가장 긴 회원 AI 작업(원고 전처리·집필 SSE 등)보다 길게 둔다. 짧게 두면 진행 중인 예약을 중간에 푼다.
  원고 전처리는 큐 대기와 회차 수에 따라 1시간을 넘을 수 있고 최대 실행 시간이 정해지지 않아, 기본 PT1H로 켜면 진행 중인 예약이 풀려 정산이 409가 된다. 그래서 #84에서도 켜지 않았고, 집필 채팅 중 AI가 강제 종료되면 예약이 남는다. 채팅의 정산·해제가 Core 장애로 실패하면 AI가 같은 `operationKey`로 약 10분 동안 다시 부르지만, 그 사이 AI가 재시작되면 재시도도 사라진다.
  (ponytail: 정리 작업 코드는 그대로 두고 운영 설정만 맞춘다.)

## 실패

ProblemDetail(`application/problem+json`)의 `code`로 구분한다. `detail`은 고정 문구이며 잔액 숫자를 싣지 않는다.

| 상태 | `code` | 뜻 |
|---|---|---|
| 400 | — | 필수 값 누락·형식 오류 |
| 403 | — | 서비스 토큰 없음·틀림 |
| 404 | `RESERVATION_NOT_FOUND` | 없거나 다른 회원의 예약 |
| 409 | `INSUFFICIENT_CREDIT` | 사용 가능 잔액(잔여−예약) 부족. 아무것도 예약하지 않음 |
| 409 | `RESERVATION_CLOSED` | 해제한 예약 정산, 정산한 예약 해제, 이미 닫힌 예약의 키로 다시 예약 |
| 422 | `INVALID_CREDIT_REQUEST` | 금액·operationKey·토큰 수 규칙 위반(같은 키의 다른 금액 예약·다른 금액 재정산 포함) |
