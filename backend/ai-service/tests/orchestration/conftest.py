import asyncio
import json
from functools import partial

import httpx
import pytest
from langgraph.checkpoint.memory import InMemorySaver

from app.orchestration import agent, chat, service

from traced import MEMBER

PREPARED = {'request': '길드 규칙은?', 'conversation': {'threadId': 't1', 'scope': f'user:{MEMBER}/work:w1'}, 'creditLimit': 50}  # Content가 만든 채팅 실행 본문


@pytest.fixture(autouse=True)
def chat_graph(monkeypatch):
    """운영의 AsyncPostgresSaver 대신 메모리 체크포인터로 대화 그래프를 컴파일한다."""
    monkeypatch.setattr(service, 'CHAT', service.build().compile(checkpointer=InMemorySaver()))


@pytest.fixture(autouse=True)
def main_waits(monkeypatch):
    """메인 모델 일시 장애 재시도의 대기(sleep)를 건너뛰고 대기 초를 모은다."""
    seen = []

    async def sleep(seconds):
        seen.append(seconds)

    monkeypatch.setattr(agent, 'sleep', sleep)
    return seen


class Upstream:
    """Core·Content의 HTTP 대역. 부른 순서와 본문을 남기고, answers로 경로 끝 이름의 응답을 바꾼다."""

    def __init__(self):
        self.calls, self.answers, self.delay = [], {}, 0

    async def __call__(self, request: httpx.Request) -> httpx.Response:
        name = request.url.path.rsplit('/', 1)[-1]
        await asyncio.sleep(self.delay)  # 취소가 걸린 채 부르면 여기서 끊겨 calls에 남지 않는다
        self.calls.append((name, request))
        answer = self.answers.get(name)
        if callable(answer):
            answer = answer(request)
        if isinstance(answer, Exception):
            raise answer
        return answer or {'verify': httpx.Response(200, json={'memberId': MEMBER, 'operator': False, 'credential': 'session'}),
                          'messages': httpx.Response(200, json=PREPARED)}.get(name, httpx.Response(200, json={'id': 'hold-1'}))

    def names(self):
        return [name for name, _ in self.calls]

    def body(self, name):
        return [json.loads(request.content) for called, request in self.calls if called == name]


@pytest.fixture
def upstream(monkeypatch):
    fake = Upstream()
    monkeypatch.setenv('CORE_AUTH_BASE_URL', 'http://core')
    monkeypatch.setenv('CONTENT_SERVICE_BASE_URL', 'http://content')
    monkeypatch.setenv('AI_SERVICE_TOKEN', 'ai-token')
    monkeypatch.setenv('INTERNAL_TOKEN', 'internal-token')
    monkeypatch.setattr(chat.httpx, 'AsyncClient', partial(httpx.AsyncClient, transport=httpx.MockTransport(fake)))
    monkeypatch.setattr(chat, 'LIMITER', chat.MemberLimiter())
    return fake
