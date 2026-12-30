"""집필 채팅 공개 SSE(DEC-73): 인증·권한·제한·예약은 스트림 전에 끝나고, 정산·해제는 실행이 어떻게 끝나도 한 번만 한다.

HTTP 서버 없이 ASGI로 앱을 직접 불러 연결 끊김까지 재현한다. Core·Content는 httpx MockTransport 대역이다.
"""

import asyncio
import json

import httpx
import pytest
from fastapi.sse import ServerSentEvent

from app.main import create_app
from app.orchestration import chat, service

from traced import MEMBER

from .conftest import PREPARED
from .stubs import QA, fake_agents, plan

PATH = '/api/v1/ai/works/w1/chat/sessions/t1/messages'
BODY = {'request': '길드 규칙은?', 'episode': 2}


@pytest.fixture
def ran(monkeypatch):
    """모델 실행 대역. 정상 완료 한 턴이고 실행한 요청과 사용자 Bearer를 남긴다."""
    seen = []

    async def stream(data, authorization=''):
        seen.append((data, authorization))
        yield ServerSentEvent(event='answer', data={'delta': '길드는'})
        yield ServerSentEvent(event='done', data={'status': 'completed', 'credits': 1.5})

    monkeypatch.setattr(service, 'stream', stream)
    return seen


async def send(app, path=PATH, method='POST', body=BODY, bearer='Bearer user', gone: asyncio.Event | None = None, on_chunk=None):
    """요청 하나를 ASGI로 보내 (상태, 헤더, 본문)을 돌려준다. gone이 켜지면 브라우저가 연결을 끊은 것이다."""
    sent, out = [json.dumps(body).encode()], {'status': None, 'headers': {}, 'body': b''}

    async def receive():
        if sent:
            return {'type': 'http.request', 'body': sent.pop(), 'more_body': False}
        await (gone or asyncio.Event()).wait()
        return {'type': 'http.disconnect'}

    async def reply(message):
        if message['type'] == 'http.response.start':
            out['status'], out['headers'] = message['status'], {k.decode().lower(): v.decode() for k, v in message['headers']}
        else:
            out['body'] += message.get('body', b'')
            if on_chunk:
                on_chunk(out['body'])

    headers = [(b'content-type', b'application/json')] + ([(b'authorization', bearer.encode())] if bearer else [])
    await app({'type': 'http', 'asgi': {'version': '3.0', 'spec_version': '2.3'}, 'http_version': '1.1', 'method': method, 'scheme': 'http', 'path': path,
               'raw_path': path.encode(), 'query_string': b'', 'root_path': '', 'headers': headers, 'client': ('t', 1), 'server': ('t', 80)}, receive, reply)
    return out


def refused(out) -> tuple[int, dict]:
    assert out['headers']['content-type'].startswith('application/json')  # SSE가 아니라 HTTP 오류다
    return out['status'], json.loads(out['body'])


def test_a_turn_is_verified_prepared_held_streamed_then_settled_once(upstream, ran):
    out = asyncio.run(send(create_app()))
    assert out['status'] == 200 and out['headers']['content-type'].startswith('text/event-stream')
    assert out['headers']['x-accel-buffering'] == 'no'
    assert [line for line in out['body'].decode().splitlines() if line.startswith('event:')] == ['event: answer', 'event: done']
    assert upstream.names() == ['verify', 'messages', 'reservations', 'settle']
    verify, prepare, reserve, settle = (request for _, request in upstream.calls)
    assert verify.headers['X-AI-Service-Token'] == 'ai-token' and verify.headers['Authorization'] == 'Bearer user'
    assert str(prepare.url) == 'http://content/internal/v1/chat/works/w1/sessions/t1/messages'
    assert (prepare.headers['X-Internal-Token'], prepare.headers['Authorization']) == ('internal-token', 'Bearer user')
    assert json.loads(prepare.content) == BODY  # 입력은 Content가 판단하므로 그대로 넘긴다
    # 예약·정산은 서비스 자격만 쓰고 사용자 Bearer를 보내지 않는다.
    assert reserve.headers['X-AI-Service-Token'] == 'ai-token' and 'Authorization' not in reserve.headers
    [hold], [paid] = upstream.body('reservations'), upstream.body('settle')
    assert hold['operationKey'].startswith('writing-chat:') and (hold['memberId'], hold['amount']) == (MEMBER, 50)
    assert paid == {'memberId': MEMBER, 'operationKey': hold['operationKey'], 'actual': 1.5}
    [(data, authorization)] = ran
    assert authorization == 'Bearer user' and data.creditReservationId == 'hold-1' and data.creditLimit == 50


def test_the_real_graph_streams_over_the_public_path(upstream, monkeypatch):
    upstream.answers['messages'] = lambda request: httpx.Response(200, json={**PREPARED, 'inputs': {'story_context': QA}})
    fake_agents(monkeypatch, plan('story_context'))
    out = asyncio.run(send(create_app()))
    assert [line[7:] for line in out['body'].decode().splitlines() if line.startswith('event: ')] == [
        'activity', 'activity', 'plan', 'started', 'activity', 'activity', 'step', 'done']
    assert upstream.names()[3:] == ['settle']


def test_editing_a_message_passes_its_index_to_content(upstream, ran):
    out = asyncio.run(send(create_app(), f'{PATH}/3', 'PUT'))
    assert out['status'] == 200
    assert upstream.calls[1][1].url.params['fromTurn'] == '3'


def test_ids_stay_one_path_segment_for_content(upstream, ran):
    asyncio.run(send(create_app(), '/api/v1/ai/works/w?1/chat/sessions/t#1/messages'))
    assert upstream.calls[1][1].url.raw_path == b'/internal/v1/chat/works/w%3F1/sessions/t%231/messages'


@pytest.mark.parametrize('bearer', [None, '', 'Basic dXNlcg==', 'Bearer '])
def test_without_a_bearer_it_is_401_and_nobody_is_called(upstream, ran, bearer):
    status, body = refused(asyncio.run(send(create_app(), bearer=bearer)))
    assert (status, body['code'], upstream.calls, ran) == (401, 'UNAUTHORIZED', [], [])


@pytest.mark.parametrize('answer, status, code', [
    (httpx.Response(401), 401, 'UNAUTHORIZED'),
    (httpx.Response(200, json={'memberId': MEMBER, 'credential': 'api-key'}), 401, 'API_KEY_NOT_ALLOWED'),
    (httpx.Response(200, json={'memberId': MEMBER}), 502, 'CORE_UPSTREAM_ERROR'),  # 자격 종류를 모르면 세션으로 치지 않는다
    (httpx.Response(200, text='<html>'), 502, 'CORE_UPSTREAM_ERROR'),
    (httpx.Response(403), 502, 'CORE_UPSTREAM_ERROR'),  # AI 서비스 토큰 설정 오류를 사용자 권한 오류로 보이지 않는다
    (httpx.ConnectError('down'), 503, 'CORE_UNAVAILABLE'),
    (httpx.ReadTimeout('slow'), 504, 'CORE_TIMEOUT'),
])
def test_only_a_member_session_core_confirmed_goes_on(upstream, ran, answer, status, code):
    upstream.answers['verify'] = answer
    got, body = refused(asyncio.run(send(create_app())))
    assert (got, body['code']) == (status, code)
    assert upstream.names() == ['verify'] and ran == []


@pytest.mark.parametrize('status, body', [
    (404, {'detail': '작품을 찾을 수 없어요.', 'code': 'CONTENT_ERROR'}),
    (403, {'detail': '이 작품을 쓸 수 없어요.'}),
    (409, {'detail': '초안이 바뀌었어요. 수정할 구간을 다시 선택해 주세요.'}),
    (422, {'detail': '새 요청과 이어가기 중 하나만 보내 주세요.'}),
])
def test_content_refusals_reach_the_browser_as_they_are_without_a_hold(upstream, ran, status, body):
    upstream.answers['messages'] = httpx.Response(status, json=body)
    assert refused(asyncio.run(send(create_app()))) == (status, body)
    assert upstream.names() == ['verify', 'messages'] and ran == []


@pytest.mark.parametrize('answer, status', [
    (httpx.Response(403), 502), (httpx.Response(500, json={'error': 'x'}), 502),
    (httpx.Response(200, json={**PREPARED, 'creditLimit': None}), 502), (httpx.ConnectError('down'), 503), (httpx.ReadTimeout('slow'), 504)])
def test_a_broken_content_answer_is_not_shown_as_the_authors_mistake(upstream, ran, answer, status):
    upstream.answers['messages'] = answer
    assert refused(asyncio.run(send(create_app())))[0] == status
    assert upstream.names() == ['verify', 'messages'] and ran == []


def test_input_only_the_ai_can_reject_is_a_422_before_the_hold(upstream, ran):
    upstream.answers['messages'] = httpx.Response(200, json={**PREPARED, 'attachments': [{'name': 'a.png', 'mediaType': 'image/png', 'data': '%%%'}]})
    assert refused(asyncio.run(send(create_app())))[0] == 422
    assert upstream.names() == ['verify', 'messages'] and ran == []


def test_without_enough_credit_it_is_409_before_the_model_and_nothing_is_released(upstream, ran):
    upstream.answers['reservations'] = httpx.Response(409, json={'detail': 'x', 'code': 'INSUFFICIENT_CREDIT'})
    assert refused(asyncio.run(send(create_app()))) == (409, {'detail': '크레딧이 부족합니다.', 'code': 'INSUFFICIENT_CREDIT'})
    assert upstream.names() == ['verify', 'messages', 'reservations'] and ran == []


def test_an_uncertain_reservation_is_released_with_the_same_key(upstream, ran):
    upstream.answers['reservations'] = httpx.ReadTimeout('slow')
    assert refused(asyncio.run(send(create_app())))[0] == 504
    assert upstream.names() == ['verify', 'messages', 'reservations', 'release'] and ran == []
    assert upstream.body('release')[0]['operationKey'] == upstream.body('reservations')[0]['operationKey']


@pytest.mark.parametrize('events', [
    [ServerSentEvent(event='error', data={'message': '실패'})],
    [ServerSentEvent(event='answer', data={'delta': '길'})],  # done 없이 끝남
    [ServerSentEvent(event='done', data={'status': 'completed', 'credits': 2}), ServerSentEvent(event='error', data={'message': '실패'})],
])
def test_a_failed_run_releases_once_and_never_settles(upstream, monkeypatch, events):
    async def stream(data, authorization=''):
        for event in events:
            yield event
    monkeypatch.setattr(service, 'stream', stream)
    assert asyncio.run(send(create_app()))['status'] == 200
    assert upstream.names()[3:] == ['release']


def test_the_settled_amount_never_exceeds_the_hold(upstream, monkeypatch):
    async def stream(data, authorization=''):
        yield ServerSentEvent(event='done', data={'credits': 70})
    monkeypatch.setattr(service, 'stream', stream)
    asyncio.run(send(create_app()))
    assert upstream.body('settle')[0]['actual'] == 50


def test_a_settlement_core_keeps_refusing_ends_as_one_release(upstream, ran):
    upstream.answers['settle'] = lambda request: httpx.Response(503)
    asyncio.run(send(create_app()))
    assert upstream.names()[3:] == ['settle', 'settle', 'release']


@pytest.mark.parametrize('waits', ['model', 'send'])
def test_leaving_midway_stops_the_run_first_and_then_releases_the_hold_once(upstream, monkeypatch, waits):
    """끊김 취소가 해제 호출까지 취소하면 크레딧이 묶인다. 모델을 기다리다 끊기든, 이벤트를 내보내다 끊기든 같다."""
    log = []

    async def stream(data, authorization=''):
        try:
            yield ServerSentEvent(event='answer', data={'delta': '길'})
            if waits == 'model':
                await asyncio.sleep(60)
            while True:
                yield ServerSentEvent(event='answer', data={'delta': '드'})
        finally:
            log.append(upstream.names()[3:])  # 실행이 멈춘 때까지 닫은 예약

    monkeypatch.setattr(service, 'stream', stream)

    async def leave():
        gone = asyncio.Event()
        await asyncio.wait_for(send(create_app(), gone=gone, on_chunk=lambda body: gone.set()), 5)
        await asyncio.sleep(0.05)

    asyncio.run(leave())
    assert log == [[]]  # 예약을 풀기 전에 실행이 멈췄고 한 번만 멈췄다
    assert upstream.names()[3:] == ['release']


def test_leaving_before_the_first_event_still_releases_the_hold_and_the_seat(upstream, ran):
    async def leave():
        gone, app = asyncio.Event(), create_app()
        gone.set()
        for _ in range(5):  # 자리가 새면 네 번째부터 429다
            assert (await asyncio.wait_for(send(app, gone=gone), 5))['status'] in (200, None)

    asyncio.run(leave())
    closed = [name for name in upstream.names() if name in ('release', 'settle')]
    assert len(closed) == 5 == upstream.names().count('reservations')


def test_a_run_that_finished_is_settled_even_if_the_reader_left_during_settlement(upstream, ran):
    upstream.delay = 0.05  # 정산 응답을 기다리는 사이에 끊긴다

    async def leave():
        gone = asyncio.Event()
        await asyncio.wait_for(send(create_app(), gone=gone, on_chunk=lambda body: b'event: done' in body and gone.set()), 5)

    asyncio.run(leave())
    assert upstream.names()[3:] == ['settle']


def test_the_fourth_simultaneous_turn_is_429_before_content_and_the_seat_comes_back(upstream, monkeypatch):
    async def run():
        go, started = asyncio.Event(), []

        async def stream(data, authorization=''):
            started.append(1)
            await go.wait()
            yield ServerSentEvent(event='done', data={'credits': 0})

        monkeypatch.setattr(service, 'stream', stream)
        app = create_app()
        running = [asyncio.create_task(send(app)) for _ in range(3)]
        while len(started) < 3:
            await asyncio.sleep(0)
        before = len(upstream.calls)
        status, body = refused(await send(app))
        assert (status, body['detail']) == (429, 'AI 요청을 처리하는 중이에요. 진행 중인 요청이 끝난 뒤 다시 시도해 주세요.')
        assert upstream.names()[before:] == ['verify']
        go.set()
        await asyncio.gather(*running)
        assert (await send(app))['status'] == 200

    asyncio.run(run())


def test_a_member_starts_at_most_thirty_turns_a_minute():
    now = [0.0]
    limiter = chat.MemberLimiter(now=lambda: now[0])
    for _ in range(30):
        with limiter.seat('a'):
            pass
    with pytest.raises(chat.ChatRejected) as refused_:
        limiter.seat('a').__enter__()
    assert refused_.value.status == 429
    with limiter.seat('b'):
        pass
    now[0] = 60.0
    with limiter.seat('a'):
        pass


def test_the_old_internal_stream_and_every_other_public_ai_path_are_closed():
    paths = create_app().openapi()['paths']
    public = '/api/v1/ai/works/{work_id}/chat/sessions/{thread_id}/messages'
    assert {path: set(paths[path]) for path in paths if not path.startswith('/internal/')} == {public: {'post'}, public + '/{index}': {'put'}}
    assert '/internal/v1/orchestrations/stream' not in paths
