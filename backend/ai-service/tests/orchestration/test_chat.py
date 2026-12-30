"""집필 채팅 공개 SSE(DEC-73): 인증·권한·제한·예약은 스트림 전에 끝나고, 정산·해제는 실행이 어떻게 끝나도 한 번만 한다.

HTTP 서버 없이 ASGI로 앱을 직접 불러 연결 끊김까지 재현한다. Core·Content는 httpx MockTransport 대역이다.
"""

import asyncio
import json
import time

import httpx
import pytest
from fastapi.sse import ServerSentEvent

from app.main import create_app
from app.manuscript_review.models import ReviewResponse
from app.orchestration import chat, service

from traced import MEMBER

from .conftest import PREPARED
from .stubs import DRAFT, PATCH, QA, REVIEW, FakeMain, fake_agents, plan
from .test_page_mcp import EDIT, PAGE, content, only_content, writes
from .test_service import versions

RELEASE_WAITS = getattr(chat, 'RELEASE_WAITS', ())
PATH = '/api/v1/ai/works/w1/chat/sessions/t1/messages'
BODY = {'request': '길드 규칙은?', 'episode': 2}


@pytest.fixture
def ran(monkeypatch):
    """모델 실행 대역. 정상 완료 한 턴이고 실행한 요청과 사용자 Bearer를 남긴다."""
    seen = []

    async def stream(data, authorization='', control=None):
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


@pytest.mark.parametrize('bearer', [None, '', 'Basic dXNlcg==', 'Bearer ', 'Bearer 토큰'])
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


@pytest.mark.parametrize('broken, at', [
    ({'scope': {'token': 'SECRET'}}, 'scope'), ({'target': {'workId': 'w1', 'episode': 'SECRET'}}, 'target.episode'), ({'unknown': 'SECRET'}, 'unknown'),
    ({'request': None}, ''), ({'attachments': [{'name': 'a', 'mediaType': 'image/png', 'data': '%%%'}], 'target': {'episode': 1}}, 'target.workId')])
def test_a_body_content_built_wrong_is_a_502_and_only_its_place_is_logged(upstream, ran, caplog, broken, at):
    upstream.answers['messages'] = httpx.Response(200, json={**PREPARED, **broken})
    status, body = refused(asyncio.run(send(create_app())))
    assert (status, body['code']) == (502, 'CONTENT_UPSTREAM_ERROR') and ran == []
    assert at in caplog.text and 'writing chat body' in caplog.text and 'SECRET' not in caplog.text and '%%%' not in caplog.text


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
    async def stream(data, authorization='', control=None):
        for event in events:
            yield event
    monkeypatch.setattr(service, 'stream', stream)
    assert asyncio.run(send(create_app()))['status'] == 200
    assert upstream.names()[3:] == ['release']


def test_the_settled_amount_never_exceeds_the_hold(upstream, monkeypatch):
    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='done', data={'credits': 70})
    monkeypatch.setattr(service, 'stream', stream)
    asyncio.run(send(create_app()))
    assert upstream.body('settle')[0]['actual'] == 50


def test_a_finished_turn_is_settled_later_with_the_same_key_when_core_is_down(upstream, ran, monkeypatch):
    """저장된 답이 Core 순간 장애 때문에 무료가 되지 않는다."""
    monkeypatch.setattr(chat, 'RELEASE_WAITS', (0.02,) * 3)
    upstream.answers['settle'] = lambda request: None if upstream.names().count('settle') > 3 else httpx.Response(503)

    async def run():
        await send(create_app())
        await asyncio.sleep(0.3)

    asyncio.run(run())
    assert upstream.names()[3:] == ['settle'] * 4 and not chat.BACKGROUND
    assert len({(body['operationKey'], body['actual']) for body in upstream.body('settle')}) == 1


@pytest.mark.parametrize(('status', 'code'), [(422, 'INVALID_CREDIT_REQUEST'), (404, 'RESERVATION_NOT_FOUND')])
def test_a_settlement_core_refuses_for_good_ends_as_one_release(upstream, ran, status, code):
    upstream.answers['settle'] = lambda request: httpx.Response(status, json={'code': code})
    asyncio.run(send(create_app()))
    assert upstream.names()[3:] == ['settle', 'release']


@pytest.mark.parametrize('action', ['settle', 'release'])
def test_a_hold_core_already_closed_is_not_retried_or_logged_as_left_open(upstream, ran, monkeypatch, caplog, action):
    monkeypatch.setattr(chat, 'RELEASE_WAITS', (0.02,) * 3)
    upstream.answers[action] = lambda request: httpx.Response(409, json={'code': 'RESERVATION_CLOSED'})
    if action == 'release':
        async def stream(data, authorization='', control=None):
            yield ServerSentEvent(event='error', data={'message': '실패'})
        monkeypatch.setattr(service, 'stream', stream)

    async def run():
        await send(create_app())
        await asyncio.sleep(0.2)

    asyncio.run(run())
    assert upstream.names()[3:] == [action] and 'left open' not in caplog.text


async def left(send_body=BODY, after=b'event: ', settle=0.05):
    """첫 이벤트를 받고 나간다. 서버의 정리가 끝날 때까지 기다린다."""
    gone = asyncio.Event()
    await asyncio.wait_for(send(create_app(), body=send_body, gone=gone, on_chunk=lambda body: after in body and gone.set()), 10)
    await asyncio.sleep(settle)


@pytest.mark.parametrize('waits', ['model', 'send'])
def test_leaving_midway_lets_the_running_step_finish_and_only_then_frees_the_hold_and_the_seat(upstream, monkeypatch, waits):
    """바로 취소하면 스레드의 초안 저장은 계속되는데 체크포인트가 없어 다시 승인할 때 두 번 붙고, 유료 호출이 도는 동안 자리도 풀린다."""
    log = []

    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='answer', data={'delta': '길'})
        while not control.drain_requested:
            if waits == 'send':
                yield ServerSentEvent(event='answer', data={'delta': '드'})
            await asyncio.sleep(0)
        await asyncio.sleep(0.05)  # 진행 중이던 노드
        yield ServerSentEvent(event='step', data={})  # 받는 쪽이 없어도 실행은 멈출 곳까지 간다
        log.append((upstream.names()[3:], chat.LIMITER.running[MEMBER]))

    monkeypatch.setattr(service, 'stream', stream)
    asyncio.run(left())
    assert log == [([], 1)]
    assert upstream.names()[3:] == ['release'] and chat.LIMITER.running[MEMBER] == 0


def test_a_step_that_never_ends_is_cancelled_after_the_grace_time(upstream, monkeypatch):
    stopped = []

    async def stream(data, authorization='', control=None):
        try:
            yield ServerSentEvent(event='answer', data={'delta': '길'})
            await asyncio.sleep(60)
        finally:
            stopped.append(upstream.names()[3:])

    monkeypatch.setattr(service, 'stream', stream)
    monkeypatch.setattr(chat, 'STEP_GRACE', 0.05)
    asyncio.run(left())
    assert stopped == [[]] and upstream.names()[3:] == ['release']


def test_a_turn_that_finishes_after_the_reader_left_is_settled(upstream, monkeypatch):
    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='answer', data={'delta': '길'})
        await asyncio.sleep(0.05)
        yield ServerSentEvent(event='done', data={'credits': 2})

    monkeypatch.setattr(service, 'stream', stream)
    asyncio.run(left())
    assert upstream.names()[3:] == ['settle'] and upstream.body('settle')[0]['actual'] == 2


# 실제 그래프로 끊는다: 스레드에서 도는 동기 노드·도구 안에서 연결이 끊긴 순간을 재현한다.

class Leaver:
    """감싼 동기 함수가 도는 동안 브라우저가 나간다."""

    def __init__(self):
        self.gone, self.loop = None, None

    def during(self, call):
        def wrapped(*args, **kwargs):
            self.loop.call_soon_threadsafe(self.gone.set)
            time.sleep(0.2)  # 끊김이 서버에 닿을 때까지
            return call(*args, **kwargs)
        return wrapped

    def run(self, upstream, **prepared):
        """이 실행 본문으로 한 턴을 보내고 서버가 정리를 마칠 때까지 기다린다. 정산·해제 이름을 돌려준다."""
        before = len(upstream.calls)
        upstream.answers['messages'] = lambda request: httpx.Response(200, json={'conversation': PREPARED['conversation'], 'creditLimit': 50, **prepared})

        async def go():
            self.gone, self.loop = asyncio.Event(), asyncio.get_running_loop()
            await asyncio.wait_for(send(create_app(), gone=self.gone), 10)
        asyncio.run(go())
        return [name for name in upstream.names()[before:] if name in ('settle', 'release')]


def saved():
    return asyncio.run(service.history('t1', PREPARED['conversation']['scope'])).turns


def test_leaving_right_after_approving_saves_the_draft_once_and_keeps_the_approved_turn(upstream, monkeypatch):
    fake_agents(monkeypatch, plan('writing_editing'))
    applied, leave = [], Leaver()

    def apply_writing(*args, **kwargs):
        applied.append(args)
        return {'episode': 11, 'revision': 5}

    monkeypatch.setattr(service.content_mcp, 'apply_writing', leave.during(apply_writing))
    assert leave.run(upstream, request='11화 써줘', inputs={'writing_editing': DRAFT}, target={'workId': 'w1', 'episode': 11}) == ['settle']
    assert saved()[-1].reply.awaitingApproval == 'writing_editing'
    assert leave.run(upstream, resume={'approved': True}) == ['settle']
    [turn] = saved()
    assert (turn.reply.status, turn.reply.awaitingApproval, turn.reply.steps[0].applied.revision) == ('completed', None, 5)
    leave.run(upstream, resume={'approved': True})  # 다시 승인해도 이어 갈 대기가 없다
    assert len(applied) == 1


def test_leaving_during_a_tool_starts_no_further_model_call_and_is_free(upstream, monkeypatch):
    calls, leave = fake_agents(monkeypatch, plan('story_context', 'rating')), Leaver()
    monkeypatch.setattr(service.tools.story_qa, 'answer', leave.during(service.tools.story_qa.answer))
    assert leave.run(upstream, request='길드 규칙은?', inputs={'story_context': QA}, target={'workId': 'w1', 'episode': 3}) == ['release']
    assert len(calls.main) == 1 and 'story_context' in [c[0] for c in calls] and 'rating' not in [c[0] for c in calls]
    monkeypatch.setattr(service.tools.story_qa, 'answer', lambda *args: pytest.fail('멈춘 턴을 이어 실행하지 않는다'))
    calls = fake_agents(monkeypatch, plan('story_context'))  # 같은 대화의 다음 요청은 새 턴으로 정상 실행된다
    assert Leaver().run(upstream, request='다시 물을게', inputs={'story_context': QA}) == ['settle']
    assert [t.request for t in saved()] == ['다시 물을게']


@pytest.mark.parametrize('leaves', [True, False])
def test_leaving_during_a_rewrite_starts_no_new_review_and_never_shows_the_old_one_for_the_new_text(upstream, monkeypatch, leaves):
    fake_agents(monkeypatch, plan('writing_editing', 'manuscript_review'))
    versions(monkeypatch)
    reviewed, leave = [], Leaver()

    def review_candidate(data, base, written, scope=None):
        reviewed.append(written['after'])
        return ReviewResponse(workId=data.workId, episode=data.episode, revision=base['revision'], check=data.check, gaps=[], model='m',
                              providerResponseId='r', usage=None, findings=[], candidate={'selection': None})

    monkeypatch.setattr(service.tools.manuscript_review, 'review_candidate', review_candidate)
    leave.run(upstream, request='고치고 검수해줘', target={'workId': 'w1', 'episode': 3}, inputs={'writing_editing': PATCH, 'manuscript_review': REVIEW})
    patch = service.tools.writing.patch
    if leaves:
        monkeypatch.setattr(service.tools.writing, 'patch', leave.during(patch))
    assert leave.run(upstream, resume={'approved': False, 'refresh': True}) == ['settle']
    writing, review = saved()[-1].reply.steps
    assert writing.result.after == '버전2'
    assert reviewed == (['버전1'] if leaves else ['버전1', '버전2'])
    assert (review.status, review.error, review.result is None) == (('skipped', service.REVIEW_LEFT, True) if leaves else ('completed', None, False))
    if leaves:  # 돌아와 다시 쓰면 검수도 다시 돈다
        monkeypatch.setattr(service.tools.writing, 'patch', patch)
        Leaver().run(upstream, resume={'approved': False, 'refresh': True})
        review = saved()[-1].reply.steps[1]
        assert reviewed == ['버전1', '버전3'] and (review.status, review.error) == ('completed', None)


@pytest.mark.parametrize('at', ['finish', 'summarize'])
def test_an_answer_already_saved_is_settled_even_if_the_reader_left_before_the_summary(upstream, monkeypatch, at):
    calls, leave = fake_agents(monkeypatch, plan('story_context')), Leaver()
    for n in range(service.HISTORY_TURNS):
        Leaver().run(upstream, request=f'{n}번째', inputs={'story_context': QA})
    if at == 'summarize':
        monkeypatch.setattr(service, 'summarize', leave.during(service.summarize))
    else:
        monkeypatch.setattr(service, '_refs', leave.during(service._refs))  # finish가 턴을 저장하는 중
    assert leave.run(upstream, request='마지막', inputs={'story_context': QA}) == ['settle']
    assert upstream.body('settle')[-1]['actual'] > 0
    assert saved()[-1].request == '마지막' and len(saved()) == service.HISTORY_TURNS + 1
    assert [c[0] for c in calls].count('summary') == (1 if at == 'summarize' else 0)  # 새 유료 호출은 시작하지 않는다


@pytest.mark.parametrize('during', ['write', 'model'])
def test_leaving_while_an_approved_write_runs_never_reuses_that_approval_for_the_next_write(upstream, monkeypatch, during):
    """멈춘 자리에 옛 승인 카드가 남으면, 다시 누른 승인이 작가가 보지 못한 다음 쓰기까지 승인한다. 쓰기 뒤 모델 호출이 상한을 넘겨 취소돼도 같다."""
    calls = fake_agents(monkeypatch, only_content(('world_studio_edit_draft', EDIT), ('work_update', {'id': 'w1', 'data': {'title': '새 제목'}})))
    log, leave = content(monkeypatch), Leaver()
    assert leave.run(upstream, request='고쳐줘', page=PAGE, target={'workId': 'w1', 'episode': 3}) == ['settle']
    asked = len(calls.main)
    if during == 'write':
        monkeypatch.setattr(service.content_mcp, 'call', leave.during(service.content_mcp.call))
    else:
        monkeypatch.setattr(FakeMain, '_generate', leave.during(FakeMain._generate))
        monkeypatch.setattr(chat, 'STEP_GRACE', 0.02)
    assert leave.run(upstream, resume={'approved': True}) == ['release']
    assert [name for name, _ in writes(log)] == ['world_studio_edit_draft'] and len(calls.main) == asked + (during == 'model')
    [turn] = saved()
    assert (turn.reply.status, turn.reply.awaitingApproval, turn.reply.message) == ('cancelled', None, service.LEFT_MESSAGE)
    assert [(s.feature, s.applied.revision) for s in turn.reply.steps] == [('content_action', 5)]  # 이미 저장된 쓰기는 기록에 남는다
    Leaver().run(upstream, resume={'approved': True})
    assert [name for name, _ in writes(log)] == ['world_studio_edit_draft']


def test_a_release_core_cannot_take_yet_is_retried_in_the_background_without_holding_the_reader(upstream, monkeypatch):
    """배포는 web과 Core를 함께 멈춘다. 곧바로 두 번만 부르면 예약이 잠긴 채 남는다."""
    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='error', data={'message': '실패'})

    monkeypatch.setattr(service, 'stream', stream)
    monkeypatch.setattr(chat, 'RELEASE_WAITS', (0.05, 0.05, 0.05))
    upstream.answers['release'] = lambda request: None if upstream.names().count('release') > 4 else httpx.ConnectError('down')

    async def run():
        await send(create_app())
        ended = upstream.names()[3:]
        await asyncio.sleep(0.5)
        return ended

    assert asyncio.run(run()) == ['release', 'release'] and chat.LIMITER.running[MEMBER] == 0
    assert upstream.names()[3:] == ['release'] * 5 and not chat.BACKGROUND
    assert len({hold['operationKey'] for hold in upstream.body('release')}) == 1
    assert sum(chat.RELEASE_WAITS) < 1 and sum(RELEASE_WAITS) >= 300  # Core 재시작(healthy 대기 최대 약 200초)보다 길다


def test_shutdown_stops_open_turns_and_releases_their_holds(upstream, monkeypatch):
    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='answer', data={'delta': '길'})
        while not control.drain_requested:
            await asyncio.sleep(0)

    monkeypatch.setattr(service, 'stream', stream)

    async def run():
        started = asyncio.Event()
        request = asyncio.create_task(send(create_app(), on_chunk=lambda body: started.set()))
        await started.wait()
        request.cancel()  # uvicorn이 --timeout-graceful-shutdown 뒤에 하는 일. 기다리지 않고 lifespan을 닫는다
        await chat.shutdown()
        return upstream.names()[3:]

    assert asyncio.run(run()) == ['release'] and not chat.OPEN


def test_shutdown_does_not_wait_for_a_step_longer_than_its_own_limit(upstream, monkeypatch):
    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='answer', data={'delta': '길'})
        await asyncio.sleep(60)

    monkeypatch.setattr(service, 'stream', stream)
    monkeypatch.setattr(chat, 'SHUTDOWN_GRACE', 0.05)

    async def run():
        started = asyncio.Event()
        request = asyncio.create_task(send(create_app(), on_chunk=lambda body: started.set()))
        await started.wait()
        await asyncio.wait_for(chat.shutdown(), 5)
        request.cancel()
        return upstream.names()[3:]

    assert asyncio.run(run()) == ['release']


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

        async def stream(data, authorization='', control=None):
            started.append(1)
            await go.wait()
            yield ServerSentEvent(event='done', data={'credits': 0})

        monkeypatch.setattr(service, 'stream', stream)
        upstream.answers['messages'] = lambda request: httpx.Response(200, json={**PREPARED, 'conversation': {**PREPARED['conversation'], 'threadId': request.url.path.split('/')[-2]}})
        app = create_app()
        running = [asyncio.create_task(send(app, PATH.replace('t1', f't{n}'))) for n in range(3)]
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


def test_a_conversation_still_stopping_refuses_the_next_turn_until_its_step_is_saved(upstream, monkeypatch):
    """나간 뒤에도 승인한 반영이 도는 동안은 옛 승인 카드가 보인다. 그때 다시 승인하면 같은 글이 두 번 붙는다."""
    async def stream(data, authorization='', control=None):
        yield ServerSentEvent(event='answer', data={'delta': '길'})
        await asyncio.sleep(0.2)

    monkeypatch.setattr(service, 'stream', stream)

    async def run():
        gone, app = asyncio.Event(), create_app()
        first = asyncio.create_task(send(app, gone=gone, on_chunk=lambda body: gone.set()))
        await gone.wait()
        status, body = refused(await send(app))
        assert (status, body['detail']) == (409, '이 대화의 앞선 작업을 마무리하는 중이에요. 잠시 후 다시 시도해 주세요.')
        assert upstream.names().count('messages') == 1  # Content 확인(최대 30초)을 기다리기 전에 거절한다
        await first
        assert (await send(app))['status'] == 200

    asyncio.run(run())


def test_a_conversation_is_taken_while_content_checks_it_and_given_back_when_that_fails(upstream, ran):
    async def run():
        app = create_app()
        upstream.answers['messages'] = httpx.Response(404, json={'detail': '없음'})
        upstream.delay = 0.02
        both = await asyncio.gather(send(app), send(app))
        assert sorted(out['status'] for out in both) == [404, 409]
        del upstream.answers['messages']
        assert (await send(app))['status'] == 200

    asyncio.run(run())
    assert not chat.OPEN


def test_another_member_naming_the_same_conversation_does_not_block_its_owner(upstream, monkeypatch):
    async def run():
        go, started = asyncio.Event(), asyncio.Event()

        async def stream(data, authorization='', control=None):
            started.set()
            await go.wait()
            yield ServerSentEvent(event='done', data={'credits': 0})

        monkeypatch.setattr(service, 'stream', stream)
        upstream.answers['verify'] = lambda request: httpx.Response(200, json={
            'memberId': request.headers['authorization'].split()[1], 'credential': 'session'})
        app = create_app()
        stranger = asyncio.create_task(send(app, bearer='Bearer stranger'))
        await started.wait()
        owner = asyncio.create_task(send(app, bearer='Bearer owner'))
        await asyncio.sleep(0.05)
        go.set()
        assert [(await turn)['status'] for turn in (stranger, owner)] == [200, 200]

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
