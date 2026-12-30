"""집필 채팅 공개 SSE(DEC-73). 브라우저가 AI로 직접 연결하는 유일한 경로다.

회원 확인·크레딧은 Core가, 작품 권한·입력 확인·실행 본문은 Content가 판단하고 AI는 그 결과를 따른다. 확인·호출 제한·예약을 모두
응답을 시작하기 전(의존성 `open_turn`)에 끝내므로 실패는 SSE가 아니라 HTTP 오류다. 예약은 실행이 끝나면 정산, 실패·끊김이면 해제로 한 번만 닫는다.
"""

import asyncio
import logging
import os
from collections import defaultdict, deque
from collections.abc import AsyncIterator
from contextlib import aclosing, contextmanager
from time import monotonic
from urllib.parse import quote
from uuid import uuid4

import anyio
import httpx
from fastapi import Request
from fastapi.responses import JSONResponse
from fastapi.sse import ServerSentEvent
from pydantic import ValidationError

from app.orchestration import service
from app.orchestration.models import OrchestrationRequest

logger = logging.getLogger(__name__)
CORE_TIMEOUT = httpx.Timeout(3, connect=1)  # Content의 Core 호출과 같다
CONTENT_TIMEOUT = httpx.Timeout(30, connect=1)  # 이어가기는 Content가 AI의 대화 이력을 다시 읽는다


class ChatRejected(Exception):
    """스트림을 시작하기 전의 거절. 본문은 Content 오류와 같은 {detail, code}다."""

    def __init__(self, status: int, detail: str, code: str | None = None):
        super().__init__(detail)
        self.status, self.code = status, code
        self.body = {'detail': detail, **({'code': code} if code else {})}


async def rejected(_request: Request, error: ChatRejected) -> JSONResponse:
    return JSONResponse(error.body, error.status, {'WWW-Authenticate': 'Bearer'} if error.status == 401 else None)


class MemberLimiter:
    """회원별 동시 3건·분당 30건(NV-03·NV-08). Content의 MemberLimiter와 같은 값·문구다. 거절된 요청은 자리도 횟수도 쓰지 않는다.

    shortcut: 이 프로세스의 메모리로만 세고 Content의 동기 경로와 따로 센다. AI를 여러 개 띄우거나 한도를 합쳐야 하면 공유 저장소로 옮긴다.
    """

    def __init__(self, concurrent: int = 3, per_minute: int = 30, now=monotonic):
        self.concurrent, self.per_minute, self.now = concurrent, per_minute, now
        self.running: dict[str, int] = defaultdict(int)
        self.starts: dict[str, deque[float]] = defaultdict(deque)

    @contextmanager
    def seat(self, member: str):
        now, starts = self.now(), self.starts[member]
        while starts and now - starts[0] >= 60:
            starts.popleft()
        if self.running[member] >= self.concurrent:
            raise ChatRejected(429, 'AI 요청을 처리하는 중이에요. 진행 중인 요청이 끝난 뒤 다시 시도해 주세요.')
        if len(starts) >= self.per_minute:
            raise ChatRejected(429, 'AI 요청이 너무 많아요. 잠시 후 다시 시도해 주세요.')
        starts.append(now)
        self.running[member] += 1
        try:
            yield
        finally:
            self.running[member] -= 1


LIMITER = MemberLimiter()


async def _post(name: str, label: str, base_key: str, token_key: str, token_header: str, path: str, *, headers: dict | None = None,
                timeout: httpx.Timeout, **body) -> httpx.Response:
    base, token = os.environ.get(base_key), os.environ.get(token_key)
    if not base or not token:
        raise ChatRejected(503, f'{label} 서비스 설정이 필요합니다.', f'{name}_UNAVAILABLE')
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            return await client.post(base.rstrip('/') + path, headers={**(headers or {}), token_header: token}, **body)
    except httpx.TimeoutException:
        raise ChatRejected(504, f'{label} 서비스 응답 시간이 초과되었습니다.', f'{name}_TIMEOUT') from None
    except httpx.HTTPError:
        raise ChatRejected(503, f'{label} 서비스를 사용할 수 없습니다.', f'{name}_UNAVAILABLE') from None


def _object(response: httpx.Response) -> dict:
    try:
        value = response.json()
    except ValueError:
        return {}
    return value if isinstance(value, dict) else {}


async def _core(path: str, label: str, **request) -> dict:
    response = await _post('CORE', label, 'CORE_AUTH_BASE_URL', 'AI_SERVICE_TOKEN', 'X-AI-Service-Token', path, timeout=CORE_TIMEOUT, **request)
    value = _object(response)
    if response.is_success and value:
        return value
    if response.status_code == 401:
        raise ChatRejected(401, '서버 인증이 필요합니다.', 'UNAUTHORIZED')
    if response.status_code == 409 and value.get('code') == 'INSUFFICIENT_CREDIT':
        raise ChatRejected(409, '크레딧이 부족합니다.', 'INSUFFICIENT_CREDIT')
    raise ChatRejected(502, f'{label} 서비스 연동에 실패했습니다.', 'CORE_UPSTREAM_ERROR')


async def _member(authorization: str) -> str:
    """Core가 확인한 회원 UUID. 토큰 내용은 AI가 읽어 판단하지 않는다(`tracing.member_id`는 추적용이다)."""
    if not authorization[:7].lower() == 'bearer ' or not authorization[7:].strip():
        raise ChatRejected(401, '서버 인증이 필요합니다.', 'UNAUTHORIZED')
    verified = await _core('/internal/v1/auth/verify', '인증', headers={'Authorization': authorization})
    if verified.get('credential') == 'api-key':
        raise ChatRejected(401, 'API Key는 MCP 접속에만 쓸 수 있어요.', 'API_KEY_NOT_ALLOWED')
    if verified.get('credential') != 'session' or not verified.get('memberId'):
        raise ChatRejected(502, '인증 서비스 응답을 확인할 수 없습니다.', 'CORE_UPSTREAM_ERROR')
    return verified['memberId']


async def _prepared(request: Request, authorization: str) -> OrchestrationRequest:
    """Content가 권한·입력을 확인하고 만든 실행 본문. 사용자에게 보일 Content의 거절은 상태·본문을 그대로 돌려준다."""
    ids = request.path_params
    path = f'/internal/v1/chat/works/{quote(ids["work_id"], safe="")}/sessions/{quote(ids["thread_id"], safe="")}/messages'
    response = await _post('CONTENT', '콘텐츠', 'CONTENT_SERVICE_BASE_URL', 'INTERNAL_TOKEN', 'X-Internal-Token', path, timeout=CONTENT_TIMEOUT,
                           headers={'Authorization': authorization, 'Content-Type': 'application/json'},
                           params={'fromTurn': ids['index']} if 'index' in ids else None, content=await request.body())
    value = _object(response)
    if response.is_error and isinstance(value.get('detail'), str):
        raise ChatRejected(response.status_code, value['detail'], value.get('code'))
    if response.is_success:
        try:
            data = OrchestrationRequest.model_validate(value)
        except ValidationError:  # 첨부 디코딩처럼 AI만 확인하는 입력 규칙
            raise ChatRejected(422, '집필 AI가 받을 수 없는 입력이에요. 첨부와 입력 내용을 확인해 주세요.') from None
        if data.creditLimit and data.conversation:
            return data
    raise ChatRejected(502, '콘텐츠 서비스 연동에 실패했습니다.', 'CONTENT_UPSTREAM_ERROR')


class Turn:
    """예약을 잡은 채팅 한 턴. `close`는 여러 번 불러도 예약을 한 번만 닫는다."""

    def __init__(self, data: OrchestrationRequest, authorization: str, member: str):
        self.data, self.authorization = data, authorization
        self.hold = {'memberId': member, 'operationKey': f'writing-chat:{uuid4()}'}
        self.credits: float | None = None  # done이 알린 확정 금액. 없으면 완료되지 않은 턴이다
        self.closed = False
        self.task: asyncio.Task | None = None

    async def reserve(self) -> None:
        try:
            reservation = await _core('/internal/v1/credits/reservations', '크레딧', json={**self.hold, 'amount': self.data.creditLimit})
        except ChatRejected as error:
            self.closed = error.code == 'INSUFFICIENT_CREDIT'  # 그 밖의 실패는 잡혔는지 모르므로 close가 해제한다
            raise
        self.data.creditReservationId = reservation.get('id')

    async def _run(self, send) -> None:
        async with send, aclosing(service.stream(self.data, self.authorization)) as events:
            async for event in events:
                if event.event == 'done':
                    self.credits = event.data.get('credits')
                elif event.event == 'error':
                    self.credits = None
                await send.send(event)

    async def events(self) -> AsyncIterator[ServerSentEvent]:
        # 실행을 별도 task에 둔다: 끊김이 이벤트를 내보내는 순간에 와도 close가 그 task를 취소해 실행을 확실히 멈춘다.
        send, receive = anyio.create_memory_object_stream[ServerSentEvent](0)
        self.task = asyncio.create_task(self._run(send))
        async with receive:
            async for event in receive:
                yield event
        await self.close()  # 화면이 스트림 끝을 본 때에는 잔액이 이미 정산돼 있다

    async def close(self) -> None:
        """실행을 멈춘 뒤 완료한 턴은 정산하고 나머지는 해제한다. 끊김의 취소가 이 호출까지 취소하지 못하게 막는다."""
        if self.closed:
            return
        self.closed = True
        with anyio.CancelScope(shield=True):
            if self.task:
                self.task.cancel()
                await asyncio.wait([self.task])
            if self.credits is None or not await self._tell('settle', actual=min(self.credits, self.data.creditLimit)):
                await self._tell('release')

    async def _tell(self, action: str, **body) -> bool:
        for _ in range(2):  # Core 순간 장애만 한 번 더. 같은 operationKey라 두 번 가도 결과는 같다
            try:
                await _core(f'/internal/v1/credits/reservations/{action}', '크레딧', json={**self.hold, **body})
                return True
            except ChatRejected as error:
                logger.warning('writing chat credit %s failed: %s %s', action, error.status, error.code)
        return False


async def open_turn(request: Request) -> AsyncIterator[Turn]:
    """회원 확인 → 호출 제한 → Content의 권한·입력 확인 → 예약. 응답이 끝나거나 끊기면 예약과 자리를 돌려준다."""
    authorization = request.headers.get('authorization', '')
    member = await _member(authorization)
    with LIMITER.seat(member):
        turn = Turn(await _prepared(request, authorization), authorization, member)
        try:
            await turn.reserve()
            yield turn
        finally:
            await turn.close()
