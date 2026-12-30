"""집필 v3 평가 실행 기록(#1029, docs/evaluation/writing-v3.md): 접수·상태·조회와 워커 실행. 정본은 Langfuse(store의 trace·관측·점수)이고 따로 저장하지 않는다.

상태는 실행 trace의 관측과 잠금(locks, #90)에서 정한다: 종료(writing_eval.finished, 여럿이면 가장 늦은 것)의 status → completed|failed, 없고 워커가 그 실행의 잠금을
잡고 있으면 running, 시작(writing_eval.started)만 있으면 워커가 죽은 것이라 failed(NO_WORKER), 접수(writing_eval.accepted)만 있으면 queued(QUEUED_LIMIT을 넘기면 failed)다.
"""
import logging
import os
import secrets
import time
from datetime import datetime, timedelta, timezone

from app import tracing
from app.evaluation.writing import locks, novelbrain, runner, store
from app.evaluation.writing.models import (Status, WritingEvaluationFailure, WritingEvaluationRequest, WritingRun, WritingRunAccepted,
                                           WritingRunDetail, WritingRuns)
from app.evaluation.writing.results import ROLES, every_mode_scored, summarize

logger = logging.getLogger(__name__)

LOOKBACK = timedelta(days=180)
QUEUED_LIMIT = timedelta(hours=2)
SETTLE_SECONDS = 30  # 종료 기록이 Langfuse에서 조회될 때까지 실행 잠금을 쥐고 기다리는 한도
ACCEPT_SECONDS = 5  # 접수 기록의 같은 한도. 요청 안에서 기다리므로 화면(15초)·운영 서비스(30초)·nginx(90초)의 응답 제한보다 짧아야 한다
NO_WORKER = '평가 워커가 응답하지 않아 끝내지 못했어요.'
NOT_QUEUED = '평가를 큐에 올리지 못했어요.'
EXPIRED = '대기 시간이 2시간을 넘어 평가를 실행하지 않았어요.'
DUPLICATE = '같은 평가가 먼저 실행돼 이 평가는 실행하지 않았어요.'
RUN_FAILED = '평가를 끝내지 못했어요.'
NOTHING_SCORED = '필수 지표를 하나도 채점하지 못한 평가가 있어요.'
# 역할이 쓰는 프롬프트(app/prompts.py SEEDS). 실행 때 production 버전을 실행 기록에 남긴다.
ROLE_PROMPTS = {
    'guard': ('decision_guard.judge',), 'main': ('orchestration.main',), 'qa': ('story_context.answer',),
    'review': ('manuscript_review.mechanical', 'manuscript_review.semantic'),
    'world': ('world_review.check', 'world_review.enrich', 'world_review.impact'),
    'editing': ('writing_editing.plan', 'writing_editing.draft', 'writing_editing.patch', 'writing_editing.plan_pick', 'writing_editing.plan_revise'),
    'research': ('web_research.search', 'research.pick', 'research.refer'), 'rating': ('rating.assess',),
}


def start(request: WritingEvaluationRequest, now: datetime | None = None) -> WritingRunAccepted:
    """실행을 접수한다: 같은 대상(전체 또는 그 역할)이 접수·대기·실행 중이면 409, 잠금용 DB를 못 쓰면 503, 실행 정보를 Langfuse에 남긴 뒤 jobs 큐에 올린다(못 올리면 실패로 닫고 503)."""
    now = now or datetime.now(timezone.utc)
    client = _client()
    roles = [request.role] if request.role else list(ROLES)
    modes = ['P'] if request.role is None else ['G', 'N'] if request.role in novelbrain.ROLES else ['G']
    busy = WritingEvaluationFailure(409, '같은 평가가 이미 대기 중이거나 실행 중이에요.')
    with locks.hold(f'accept:{_target(roles)}') as acquired:   # 목록을 읽고 접수를 남기는 사이에 온 같은 요청을 막는다
        if not acquired or locks.held([f'run:{_target(roles)}']):
            raise busy
        if any(run.status in ('queued', 'running') and run.source == 'run' and run.roles == roles and run.modes == modes for run in list_runs(now).items):
            raise busy
        run_id = f"writing-{_target(roles)}-{now.strftime('%Y%m%dT%H%M%SZ')}-{secrets.token_hex(3)}"
        run = {'id': run_id, 'label': 'v3', 'source': 'run', 'modes': modes, 'roles': roles, 'startedAt': now.isoformat(),
               'model': os.environ.get('OPENAI_MODEL') or None, 'judge': os.environ.get('EVALUATION_JUDGE_MODEL') or os.environ.get('OPENAI_MODEL') or None,
               'appCommit': os.environ.get('APP_COMMIT') or None, 'costUsd': None, 'costEstimated': True, 'prompts': _prompts(client, roles)}
        store.accepted(client, run)
        try:
            _enqueue(run)
        except Exception as error:  # 브로커 연결·인증 실패 등. 메시지에 브로커 주소·자격이 섞일 수 있어 클래스만 남긴다
            logger.error('집필 평가 %s 큐 발행 실패: %s', run_id, type(error).__name__)
            store.finished(client, run_id, 'failed', error=NOT_QUEUED)
            client.flush()
            raise WritingEvaluationFailure(503, NOT_QUEUED) from None
        client.flush()
        _wait_until_visible(client, run_id, store.ACCEPTED, ACCEPT_SECONDS)  # 먼저 풀면 다음 요청이 목록에서 이 접수를 못 보고 또 접수한다
    return WritingRunAccepted(runId=run_id)


def list_runs(now: datetime | None = None) -> WritingRuns:
    """최근 LOOKBACK 안에 접수한 실행(최신 먼저). 요약은 싣지 않는다."""
    now = now or datetime.now(timezone.utc)
    views = [view for view, _ in _views(_client(), now)]
    return WritingRuns(items=sorted(views, key=lambda run: run.startedAt, reverse=True))


def get_run(run_id: str, now: datetime | None = None) -> WritingRunDetail:
    found = _views(_client(), now or datetime.now(timezone.utc), store.trace_id(run_id))
    if not found:
        raise WritingEvaluationFailure(404, '평가 실행을 찾을 수 없어요.')
    view, finished = found[0]
    summary = (max(finished, key=lambda o: o.start_time).output or {}).get('summary') if finished else None
    return WritingRunDetail(**view.model_dump(), summary=_without_search(summary))


def run_job(run: dict) -> None:
    """워커의 실행(예외를 올리지 않는다): 다시 배달된 실행이면 아무것도 남기지 않고, 만료·중복이면 AI를 부르지 않고 실패로 닫고, 아니면 시작을 남기고 실행기를 돌린다. 잠금은 종료 기록이 조회될 때까지 쥔다."""
    client = _client()
    try:
        redelivered = _begun(client, run)  # 잠금용 DB를 못 쓸 때도 이미 있는 결과를 실패로 덮지 않게 먼저 본다
        if not redelivered:
            own = f"id:{run['id']}"
            with locks.hold(f"run:{_target(run['roles'])}", own) as acquired:
                redelivered = (not acquired and own in locks.held([own])) or _begun(client, run)
                if not redelivered:
                    _refuse_stale(client, run, acquired)
                    _execute(client, run)
                    client.flush()
                    _wait_until_visible(client, run['id'], store.FINISHED, SETTLE_SECONDS)  # 먼저 풀면 끝난 실행이 잠깐 죽은 것으로 보인다
        if redelivered:  # 종료를 또 남기면 가장 늦은 종료를 믿는 조회가 첫 배달의 결과를 버린다
            logger.warning('집필 평가 %s 다시 배달됨: 실행하지 않고 기록도 남기지 않음', run['id'])
    except WritingEvaluationFailure as error:  # 실행 전 거절과 잠금·Langfuse 확인 실패. 문구가 모두 고정이다
        logger.error('집필 평가 %s 실행하지 않음: %s', run['id'], error)
        store.finished(client, run['id'], 'failed', error=str(error))
        client.flush()


def _begun(client, run: dict) -> bool:
    """이 실행의 시작이나 종료 기록이 이미 있는가."""
    trace, accepted_at = store.trace_id(run['id']), datetime.fromisoformat(run['startedAt'])
    return any(o.trace_id == trace for name in (store.STARTED, store.FINISHED) for o in _observations(client, name=name, from_start_time=accepted_at))


def _refuse_stale(client, run: dict, acquired: bool) -> None:
    """접수한 지 오래됐거나, 같은 대상의 다른 실행이 돌고 있거나, 이 접수 뒤에 시작한 적이 있으면(큐에 둘이 쌓여 차례로 도는 경우) 거절한다."""
    now, accepted_at = datetime.now(timezone.utc), datetime.fromisoformat(run['startedAt'])
    if now - accepted_at > QUEUED_LIMIT:
        raise WritingEvaluationFailure(409, EXPIRED)
    if not acquired:
        raise WritingEvaluationFailure(409, DUPLICATE)
    started = {o.trace_id for o in _observations(client, name=store.STARTED, from_start_time=accepted_at) if o.start_time > accepted_at}
    if started and any(o.trace_id in started and (o.input or {}).get('roles') == run['roles']
                       for o in _observations(client, name=store.ACCEPTED, from_start_time=now - LOOKBACK)):
        raise WritingEvaluationFailure(409, DUPLICATE)


def _execute(client, run: dict) -> None:
    """시작을 남기고 실행기를 돌려 결과 점수와 요약을 남긴다. 실패는 고정 문구로 닫고 예외 이름만 로그에 남긴다."""
    try:
        store.started(client, run['id'])
        client.flush()  # 시작 직후 죽어도 '대기 중'으로 남지 않게 바로 보낸다
        results, scenarios, executions = runner.run(run)
        store.scores(client, results, datetime.fromisoformat(run['startedAt']))
        scored = every_mode_scored(results, run['modes'])   # 하나도 못 잰 종류가 있으면 점수·요약은 남기고 실패로 닫는다
        store.finished(client, run['id'], 'completed' if scored else 'failed', summary=summarize(results, scenarios, executions),
                       error=None if scored else NOTHING_SCORED)
    except Exception as error:  # 입력·응답 본문이 섞일 수 있어 메시지를 남기지 않는다
        logger.error('집필 평가 %s 실패: %s', run['id'], type(error).__name__)
        store.finished(client, run['id'], 'failed', error=RUN_FAILED)


def _wait_until_visible(client, run_id: str, name: str, seconds: int) -> None:
    """방금 남긴 기록이 Langfuse에서 조회될 때까지 잠금을 쥔 채 기다린다. seconds가 지나면 경고만 남긴다."""
    since, deadline = datetime.now(timezone.utc) - timedelta(minutes=5), time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            if any(o.trace_id == store.trace_id(run_id) for o in _observations(client, name=name, from_start_time=since)):
                return
        except WritingEvaluationFailure:  # 이미 접수했거나 끝난 실행이라 조회 실패로 결과를 바꾸지 않는다
            pass
        time.sleep(1)
    logger.warning('집필 평가 %s의 %s 기록이 %s초 안에 조회되지 않음', run_id, name, seconds)


def _target(roles: list[str]) -> str:
    return roles[0] if len(roles) == 1 else 'pipeline'


def _views(client, now: datetime, trace: str | None = None) -> list[tuple[WritingRun, list]]:
    """실행(trace를 주면 그것만)과 그 종료 관측."""
    # trace id만으로 거르면 Langfuse가 전 기간을 훑어 수 분 걸린다(E2E): 이름·기간으로 읽고 여기서 거른다
    def read(name, since):
        return [o for o in _observations(client, name=name, from_start_time=since) if trace in (None, o.trace_id)]
    accepted, started, finished = (read(name, now - LOOKBACK) for name in (store.ACCEPTED, store.STARTED, store.FINISHED))
    accepted, begun, done = _latest_per_trace(accepted), {o.trace_id for o in started}, {o.trace_id for o in finished}
    pending = {o.trace_id: f"id:{(o.input or {}).get('id')}" for o in accepted if o.trace_id not in done}
    held = locks.held(list(pending.values())) if pending else set()
    alive = {t for t, name in pending.items() if name in held}
    if any(t in begun and t not in alive for t in pending):   # 읽는 사이에 끝나 잠금이 풀렸을 수 있다. 잠금은 종료 기록이 보인 뒤에 풀린다
        finished += read(store.FINISHED, now - timedelta(minutes=5))
    views = []
    for a in accepted:
        own = [o for o in finished if o.trace_id == a.trace_id]
        views.append((_view(a, a.trace_id in begun, own, a.trace_id in alive, now), own))
    return views


def _view(accepted, started: bool, finished: list, alive: bool, now: datetime) -> WritingRun:
    run = dict(accepted.input or {})
    run['modes'] = [m for m in run.get('modes', []) if m != 'S']   # 2026-12-02 전 기록의 옛 검색(S)은 N으로 바뀌어 계약에 없다
    status: Status
    error = None
    finished_at = None
    if finished:
        last = max(finished, key=lambda o: o.start_time)
        status, error, finished_at = (last.output or {}).get('status', 'failed'), (last.output or {}).get('error'), last.start_time.isoformat()
    elif alive:
        status = 'running'
    elif started or now - accepted.start_time > QUEUED_LIMIT:
        status, error = 'failed', NO_WORKER
    else:
        status = 'queued'
    return WritingRun(**{**run, 'status': status, 'error': error, 'finishedAt': finished_at})


def _without_search(summary: dict | None) -> dict | None:
    """2026-12-02 전 요약에 남은 옛 검색(S) 집계를 뺀다(S는 NovelBrain N으로 바뀌어 계약에 없다)."""
    if not summary:
        return summary
    return {**summary, 'counts': {k: v for k, v in summary.get('counts', {}).items() if k != 'S'},
            'roles': [{**r, 'metrics': [m for m in r.get('metrics', []) if m.get('mode') != 'S']} for r in summary.get('roles', [])]}


def _latest_per_trace(observations: list) -> list:
    latest = {}
    for o in observations:
        if o.trace_id not in latest or o.start_time > latest[o.trace_id].start_time:
            latest[o.trace_id] = o
    return list(latest.values())


def _prompts(client, roles: list[str]) -> dict:
    """역할마다 그 역할 프롬프트의 production 버전(읽지 못하면 None: 코드 시드로 돈다)."""
    def version(name):
        try:
            return client.get_prompt(name, label='production').version
        except Exception:  # 없거나 읽지 못한 프롬프트는 버전을 모른다고 남긴다(실행을 막지 않는다)
            return None
    return {role: {'source': 'langfuse', 'versions': {name: version(name) for name in ROLE_PROMPTS[role]}} for role in roles}


def _enqueue(run: dict) -> None:
    from app.jobs.worker import run_writing_evaluation
    run_writing_evaluation.delay(run)


def _observations(client, **query) -> list:
    """Langfuse 관측(v2)을 끝까지 읽는다. 실패는 원인 메시지 없이 502다."""
    items, cursor = [], None
    try:
        while True:
            page = client.api.observations.get_many(fields='core,basic,io', limit=100, cursor=cursor, **query)
            items += [store.parsed(o) for o in page.data]
            cursor = page.meta.cursor if page.meta else None
            if not cursor:
                return items
    except Exception:  # 외부 SDK 예외 메시지는 입력을 담을 수 있다
        raise WritingEvaluationFailure(502, 'Langfuse 요청에 실패했습니다.') from None


def _client():
    if not tracing.enabled():
        raise WritingEvaluationFailure(503, 'Langfuse 설정이 필요합니다.')
    return tracing.client()
