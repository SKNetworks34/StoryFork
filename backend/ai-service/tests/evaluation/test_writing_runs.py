"""집필 v3 평가 실행 기록(app/evaluation/writing/runs.py, #1029): 접수·상태·조회·워커 실행.

상태는 실행 trace의 관측으로 정한다: 종료(finished) 관측의 status, 없으면 시작(started) = 실행 중, 접수(accepted)만 = 대기.
대기가 QUEUED_LIMIT을 넘거나 시작한 실행의 잠금이 풀렸으면 실패(워커 응답 없음)로 본다(#90).
"""
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from types import SimpleNamespace

import pytest

from app.evaluation.writing import runs, store
from app.evaluation.writing.models import WritingEvaluationRequest
from app.evaluation.writing.results import frame

NOW = datetime(2026, 11, 30, 12, 0, tzinfo=timezone.utc)


def obs(name, run_id, at, **io):
    return SimpleNamespace(name=name, trace_id=store.trace_id(run_id), start_time=at, input=io.get('input'), output=io.get('output'))


def accepted(run_id, at, role=None, **extra):
    modes = ['P'] if role is None else ['G', 'N']
    return obs(store.ACCEPTED, run_id, at, input={'id': run_id, 'label': 'v3', 'source': 'run', 'modes': modes,
                                                   'roles': list(runs.ROLES) if role is None else [role], 'startedAt': at.isoformat(), **extra})


@pytest.fixture(autouse=True)
def held(monkeypatch):
    """Postgres 잠금 대역(이름 집합). 미리 넣은 이름은 다른 연결이 잡은 것이다."""
    names = set()

    @contextmanager
    def hold(*wanted):
        acquired = names.isdisjoint(wanted)
        if acquired:
            names.update(wanted)
        try:
            yield acquired
        finally:
            if acquired:
                names.difference_update(wanted)
    monkeypatch.setattr(runs.locks, 'hold', hold)
    monkeypatch.setattr(runs.locks, 'held', lambda wanted: names & set(wanted))
    return names


@pytest.fixture
def seen(monkeypatch):
    observations = []
    monkeypatch.setattr(runs, '_observations', lambda client, **query: [o for o in observations
                                                                         if all(getattr(o, k) == v for k, v in query.items() if k in ('name', 'trace_id'))])
    monkeypatch.setattr(runs, '_client', lambda: SimpleNamespace(flush=lambda: None))
    clock = [0]
    monkeypatch.setattr(runs, 'time', SimpleNamespace(monotonic=lambda: clock[0], sleep=lambda seconds: clock.__setitem__(0, clock[0] + seconds)))
    return observations


def test_status_follows_the_last_observation_and_a_dead_worker_fails_the_run(seen, held):
    held |= {'id:b', 'id:f'}
    seen += [accepted('a', NOW - timedelta(minutes=5)),
             accepted('b', NOW - timedelta(hours=1)), obs(store.STARTED, 'b', NOW - timedelta(minutes=50)),
             accepted('c', NOW - timedelta(hours=2)), obs(store.FINISHED, 'c', NOW - timedelta(hours=1), output={'status': 'completed', 'summary': None, 'error': None}),
             accepted('d', NOW - timedelta(hours=2, minutes=1)),
             accepted('e', NOW - timedelta(hours=3)), obs(store.STARTED, 'e', NOW - timedelta(minutes=1)),   # 1분 전에 시작했지만 잠금이 없다: 죽었다
             accepted('f', NOW - timedelta(days=1)), obs(store.STARTED, 'f', NOW - timedelta(days=1))]   # 하루가 지나도 잠금이 있으면 살아 있다

    found = {run.id: run for run in runs.list_runs(NOW).items}

    assert {k: v.status for k, v in found.items()} == {'a': 'queued', 'b': 'running', 'c': 'completed', 'd': 'failed', 'e': 'failed', 'f': 'running'}
    assert found['d'].error == found['e'].error == runs.NO_WORKER and found['c'].finishedAt == (NOW - timedelta(hours=1)).isoformat()
    assert [run.id for run in runs.list_runs(NOW).items] == ['a', 'b', 'c', 'd', 'e', 'f']   # 최신 접수 먼저


def test_a_run_whose_worker_holds_the_lock_is_running_before_its_start_is_visible(seen, held):
    held.add('id:a')
    seen += [accepted('a', NOW - timedelta(hours=3))]

    assert runs.get_run('a', NOW).status == 'running'


def test_a_run_that_finishes_while_the_list_is_read_is_not_shown_as_dead(seen, monkeypatch):
    seen += [accepted('a', NOW - timedelta(minutes=9)), obs(store.STARTED, 'a', NOW - timedelta(minutes=8))]

    def released(names):   # 기록을 읽은 뒤 잠금을 보기 전에 끝나 종료 기록이 보이고 잠금이 풀렸다
        seen.append(obs(store.FINISHED, 'a', NOW, output={'status': 'completed', 'summary': None, 'error': None}))
        return set()
    monkeypatch.setattr(runs.locks, 'held', released)

    assert runs.list_runs(NOW).items[0].status == 'completed'


def test_reading_finished_runs_does_not_need_the_lock_database(seen, monkeypatch):
    monkeypatch.setattr(runs.locks, 'held', lambda names: pytest.fail('끝난 실행만 있는데 DB를 봤다'))
    seen += [accepted('c', NOW - timedelta(hours=2)), obs(store.FINISHED, 'c', NOW, output={'status': 'completed', 'summary': None, 'error': None})]

    assert runs.list_runs(NOW).items[0].status == 'completed'


def test_the_latest_finish_wins_when_a_run_was_recorded_twice(seen):
    seen += [accepted('v3', NOW - timedelta(days=3)),
             obs(store.FINISHED, 'v3', NOW - timedelta(days=2), output={'status': 'failed', 'summary': None, 'error': '이전'}),
             obs(store.FINISHED, 'v3', NOW - timedelta(days=1), output={'status': 'completed', 'summary': None, 'error': None})]

    assert runs.get_run('v3', NOW).status == 'completed'


def test_detail_carries_the_summary_and_an_unknown_run_is_404(seen):
    summary = {'counts': {'G': {'planned': 1, 'scored': 1}}, 'roles': [{'role': 'qa', 'metrics': []}]}
    seen += [accepted('v3', NOW - timedelta(days=3)), obs(store.FINISHED, 'v3', NOW - timedelta(days=2), output={'status': 'completed', 'summary': summary, 'error': None})]

    assert runs.get_run('v3', NOW).summary.counts['G'].scored == 1
    with pytest.raises(runs.WritingEvaluationFailure) as error:
        runs.get_run('nope', NOW)
    assert error.value.status == 404


def test_records_from_before_novelbrain_drop_the_old_search_mode_instead_of_failing(seen):
    summary = {'counts': {'G': {'planned': 1, 'scored': 1}, 'S': {'planned': 1, 'scored': 1}},
               'roles': [{'role': 'qa', 'metrics': [{'mode': 'S', 'metric': 'recall_at_8', 'mean': 0.5, 'scored': 1, 'planned': 1, 'productFailures': 0,
                                                     'unscored': 0, 'notApplicable': 0}]}]}
    old = accepted('old', NOW - timedelta(days=3), role='qa')
    old.input['modes'] = ['G', 'S']
    seen += [old, obs(store.FINISHED, 'old', NOW - timedelta(days=2), output={'status': 'completed', 'summary': summary, 'error': None})]

    assert runs.list_runs(NOW).items[0].modes == ['G']
    detail = runs.get_run('old', NOW)
    assert detail.modes == ['G'] and set(detail.summary.counts) == {'G'} and detail.summary.roles[0].metrics == []


def test_start_records_the_run_then_queues_it(seen, monkeypatch):
    events = []
    monkeypatch.setattr(runs, '_prompts', lambda client, roles: {})
    monkeypatch.setattr(store, 'accepted', lambda client, run: events.append(('accepted', run)))
    monkeypatch.setattr(runs, '_enqueue', lambda run: events.append(('queued', run['id'])))

    accepted_run = runs.start(WritingEvaluationRequest(role='qa'), NOW)

    (kind, run), (queued, run_id) = events
    assert (kind, queued, run_id) == ('accepted', 'queued', accepted_run.runId)
    assert run['modes'] == ['G', 'N'] and run['roles'] == ['qa'] and run['source'] == 'run' and run['startedAt'] == NOW.isoformat()
    assert accepted_run.runId.startswith('writing-qa-')


def test_roles_without_novelbrain_run_generation_only_and_the_pipeline_runs_every_role(seen, monkeypatch):
    sent = []
    monkeypatch.setattr(runs, '_prompts', lambda client, roles: {})
    monkeypatch.setattr(store, 'accepted', lambda client, run: sent.append(run))
    monkeypatch.setattr(runs, '_enqueue', lambda run: None)

    runs.start(WritingEvaluationRequest(role='guard'), NOW)
    runs.start(WritingEvaluationRequest(), NOW)
    runs.start(WritingEvaluationRequest(role='research'), NOW)   # 고증 조사는 NovelBrain을 쓰지 않는다(옛 S도 없앴다)
    runs.start(WritingEvaluationRequest(role='editing'), NOW)

    assert sent[0]['modes'] == ['G'] and sent[1]['modes'] == ['P'] and sent[1]['roles'] == list(runs.ROLES)
    assert sent[2]['modes'] == ['G'] and sent[3]['modes'] == ['G', 'N']


def test_start_refuses_while_the_same_target_is_queued_or_running(seen, monkeypatch):
    monkeypatch.setattr(runs, '_prompts', lambda client, roles: {})
    seen += [accepted('busy', NOW - timedelta(minutes=1), role='qa')]

    with pytest.raises(runs.WritingEvaluationFailure) as error:
        runs.start(WritingEvaluationRequest(role='qa'), NOW)
    assert error.value.status == 409


@pytest.fixture
def queue(monkeypatch):
    sent = []
    monkeypatch.setattr(runs, '_prompts', lambda client, roles: {})
    monkeypatch.setattr(store, 'accepted', lambda client, run: None)
    monkeypatch.setattr(runs, '_enqueue', sent.append)
    return sent


def refused(role=None):
    with pytest.raises(runs.WritingEvaluationFailure) as error:
        runs.start(WritingEvaluationRequest(role=role), NOW)
    return error.value.status


def test_two_requests_at_once_queue_one_run_and_another_role_is_not_blocked(seen, queue, held, monkeypatch):
    statuses = []

    def meanwhile(client, roles):   # 첫 요청이 목록을 읽고 아직 접수를 남기지 않은 틈
        monkeypatch.setattr(runs, '_prompts', lambda client, roles: {})
        statuses.append(refused('qa'))
        runs.start(WritingEvaluationRequest(role='guard'), NOW)
        return {}
    monkeypatch.setattr(runs, '_prompts', meanwhile)

    runs.start(WritingEvaluationRequest(role='qa'), NOW)

    assert statuses == [409] and [run['roles'] for run in queue] == [['guard'], ['qa']]
    assert not held   # 접수가 끝나면 접수 잠금은 풀린다


def test_a_live_run_keeps_refusing_and_a_dead_one_can_be_started_again(seen, queue, held):
    seen += [accepted('r1', NOW - timedelta(hours=7), role='qa'), obs(store.STARTED, 'r1', NOW - timedelta(hours=7))]
    held |= {'run:qa', 'id:r1'}
    assert refused('qa') == 409 and queue == []

    held.clear()
    runs.start(WritingEvaluationRequest(role='qa'), NOW)
    assert len(queue) == 1


def test_a_running_worker_refuses_even_when_langfuse_does_not_show_its_run_yet(seen, queue, held):
    held.add('run:pipeline')

    assert refused() == 409 and queue == []


def test_start_gives_the_accept_lock_back_when_it_fails(seen, queue, held, monkeypatch):
    def broken(run):
        raise ConnectionError
    monkeypatch.setattr(store, 'finished', lambda *a, **kw: None)
    monkeypatch.setattr(runs, '_enqueue', broken)

    assert refused('qa') == 503 and not held


def test_the_accept_lock_is_held_until_langfuse_shows_the_run(seen, queue, held, monkeypatch):
    statuses = []

    def sleep(seconds):   # 접수 기록이 아직 조회되지 않는 사이에 온 같은 요청
        statuses.append(refused('qa'))
        if len(statuses) == 2:
            seen.append(accepted(queue[0]['id'], NOW, role='qa'))
    monkeypatch.setattr(runs.time, 'sleep', sleep)

    runs.start(WritingEvaluationRequest(role='qa'), NOW)

    assert statuses == [409, 409] and not held
    assert refused('qa') == 409 and len(queue) == 1   # 이제는 목록이 막는다


def test_an_accepted_run_that_langfuse_never_shows_is_still_accepted_within_five_seconds(seen, queue, held, caplog):
    run_id = runs.start(WritingEvaluationRequest(role='qa'), NOW).runId

    assert queue[0]['id'] == run_id and not held
    assert runs.time.monotonic() == 5 and run_id in caplog.text


def test_a_run_that_could_not_be_queued_is_closed_as_failed(seen, monkeypatch):
    finished = []
    monkeypatch.setattr(runs, '_prompts', lambda client, roles: {})
    monkeypatch.setattr(store, 'accepted', lambda client, run: None)
    monkeypatch.setattr(store, 'finished', lambda client, run_id, status, **kw: finished.append((status, kw.get('error'))))

    def broken(run):
        raise ConnectionError('amqp://user:secret@broker')
    monkeypatch.setattr(runs, '_enqueue', broken)

    with pytest.raises(runs.WritingEvaluationFailure) as error:
        runs.start(WritingEvaluationRequest(), NOW)
    assert error.value.status == 503 and finished == [('failed', runs.NOT_QUEUED)]


@pytest.fixture
def worker(seen, monkeypatch):
    """워커 실행의 대역: Langfuse에 남긴 것은 바로 보인다(seen). events는 남긴 순서다."""
    events = []
    results = frame([{'run': 'r1', 'mode': 'G', 'role': 'qa', 'case': 'q1', 'rep': 0, 'metric': 'geval', 'value': 1.0, 'status': 'scored'}])

    def finished(client, run_id, status, summary=None, error=None):
        events.append((status, error))
        seen.append(obs(store.FINISHED, run_id, datetime.now(timezone.utc), output={'status': status, 'summary': summary, 'error': error}))
    monkeypatch.setattr(runs, '_client', lambda: SimpleNamespace(flush=lambda: events.append('flush')))
    monkeypatch.setattr(store, 'started', lambda client, run_id: events.append('started'))
    monkeypatch.setattr(store, 'scores', lambda client, rows, at: events.append(('scores', len(rows), at)))
    monkeypatch.setattr(store, 'finished', finished)
    monkeypatch.setattr(runs.runner, 'run', lambda run: events.append('run') or (results, None, None))
    return events


def job(minutes=1, role='qa'):
    at = datetime.now(timezone.utc) - timedelta(minutes=minutes)
    return {'id': 'r1', 'modes': ['G'], 'roles': [role] if role else list(runs.ROLES), 'startedAt': at.isoformat()}


def test_the_worker_records_start_scores_and_the_summary(seen, worker, held):
    run = job()

    runs.run_job(run)

    # 시작은 바로 보낸다: 시작 직후 죽어도 '대기 중'으로 남지 않는다
    assert worker == ['started', 'flush', 'run', ('scores', 1, datetime.fromisoformat(run['startedAt'])), ('completed', None), 'flush']
    assert seen[-1].output['summary'] is not None and not held


def test_the_worker_holds_its_locks_until_the_finish_is_visible(seen, worker, held, monkeypatch):
    during, waits = [], []
    run = runs.runner.run
    monkeypatch.setattr(runs.runner, 'run', lambda job: during.append(set(held)) or run(job))
    record = store.finished
    monkeypatch.setattr(store, 'finished', lambda *a, **kw: record(*a, **kw) or waits.append(seen.pop()))   # 아직 조회되지 않는다

    def sleep(seconds):
        waits.append(set(held))
        if len(waits) == 3:
            seen.append(waits[0])
    monkeypatch.setattr(runs.time, 'sleep', sleep)

    runs.run_job(job())

    assert during == [{'run:qa', 'id:r1'}] and waits[1:] == [{'run:qa', 'id:r1'}] * 2 and not held


def test_a_finish_that_never_becomes_visible_gives_the_locks_back_and_stays_completed(seen, worker, held, monkeypatch):
    clock = iter(range(0, 10_000, 10))
    monkeypatch.setattr(runs, 'time', SimpleNamespace(sleep=lambda seconds: None, monotonic=lambda: next(clock)))
    read = runs._observations

    def unreadable(client, **query):
        if query['name'] == store.FINISHED and 'run' in worker:   # 실행한 뒤부터 읽지 못한다
            raise runs.WritingEvaluationFailure(502, 'Langfuse 요청에 실패했습니다.')
        return read(client, **query)
    monkeypatch.setattr(runs, '_observations', unreadable)

    runs.run_job(job())

    assert [e for e in worker if e[0] in ('completed', 'failed')] == [('completed', None)] and not held


def test_a_job_that_waited_too_long_is_closed_without_calling_the_model(worker):
    runs.run_job(job(minutes=121))

    assert worker == [('failed', runs.EXPIRED), 'flush']


def test_a_job_within_two_hours_still_runs(worker):
    runs.run_job(job(minutes=119))

    assert 'run' in worker


def test_a_job_whose_target_is_already_running_is_closed_without_calling_the_model(worker, held):
    held.add('run:qa')

    runs.run_job(job())

    assert worker == [('failed', runs.DUPLICATE), 'flush'] and held == {'run:qa'}   # 남의 잠금은 그대로다


@pytest.mark.parametrize('role, started_ago, runs_it', [('qa', 5, False), ('qa', 15, True), ('guard', 5, True)])
def test_a_job_is_replaced_only_by_a_run_of_the_same_target_that_started_after_it_was_accepted(seen, worker, role, started_ago, runs_it):
    now = datetime.now(timezone.utc)
    seen += [accepted('other', now - timedelta(minutes=20), role=role), obs(store.STARTED, 'other', now - timedelta(minutes=started_ago)),
             obs(store.FINISHED, 'other', now - timedelta(minutes=2), output={'status': 'completed', 'summary': None, 'error': None})]

    runs.run_job(job(minutes=10))

    assert ('run' in worker) is runs_it
    assert runs_it or worker == [('failed', runs.DUPLICATE), 'flush']


@pytest.mark.parametrize('minutes', [10, 180])   # 2시간 넘게 돈 뒤 다시 배달돼도 만료로 닫지 않는다
@pytest.mark.parametrize('database_down', [False, True])
def test_a_finished_run_delivered_again_keeps_its_result(seen, worker, held, monkeypatch, minutes, database_down):
    now, run = datetime.now(timezone.utc), job(minutes=minutes)
    summary = {'counts': {'G': {'planned': 1, 'scored': 1}}, 'roles': []}
    seen += [accepted('r1', now - timedelta(minutes=minutes), role='qa'), obs(store.STARTED, 'r1', now - timedelta(minutes=minutes - 1)),
             obs(store.FINISHED, 'r1', now - timedelta(minutes=1), output={'status': 'completed', 'summary': summary, 'error': None})]
    if database_down:
        def unavailable(*names):
            raise runs.WritingEvaluationFailure(503, '확인하지 못했어요.')
        monkeypatch.setattr(runs.locks, 'hold', unavailable)

    runs.run_job(run)

    after = runs.get_run('r1')
    assert worker == [] and after.status == 'completed' and after.summary.counts['G'].scored == 1


@pytest.mark.parametrize('minutes', [10, 180])
@pytest.mark.parametrize('start_visible', [True, False])
def test_a_running_run_delivered_again_is_left_alone(seen, worker, held, minutes, start_visible):
    now = datetime.now(timezone.utc)
    held |= {'run:qa', 'id:r1'}
    seen.append(accepted('r1', now - timedelta(minutes=minutes), role='qa'))
    if start_visible:
        seen.append(obs(store.STARTED, 'r1', now - timedelta(minutes=minutes - 1)))

    runs.run_job(job(minutes=minutes))

    assert worker == [] and runs.get_run('r1').status == 'running' and held == {'run:qa', 'id:r1'}


def test_a_run_that_finishes_just_before_its_second_delivery_looks_at_the_locks_is_left_alone(seen, worker, monkeypatch):
    @contextmanager
    def busy(*names):   # 첫 배달이 잠금을 쥔 순간 놓쳤고, 곧 종료 기록이 보인 뒤 풀렸다
        seen.append(obs(store.FINISHED, 'r1', datetime.now(timezone.utc), output={'status': 'completed', 'summary': None, 'error': None}))
        yield False
    monkeypatch.setattr(runs.locks, 'hold', busy)

    runs.run_job(job())

    assert worker == []


@pytest.mark.parametrize('part', ['locks', 'langfuse'])
def test_a_job_that_cannot_check_for_duplicates_is_closed_without_calling_the_model(worker, held, monkeypatch, part):
    def unavailable(*args, **kwargs):
        raise runs.WritingEvaluationFailure(503, '확인하지 못했어요.')
    monkeypatch.setattr(*((runs.locks, 'hold') if part == 'locks' else (runs, '_observations')), unavailable)

    runs.run_job(job())

    assert worker == [('failed', '확인하지 못했어요.'), 'flush'] and not held


def test_a_failing_run_is_closed_with_a_fixed_message_and_no_details(worker, held, monkeypatch, caplog):
    def broken(run):
        raise RuntimeError('원고 본문이 섞인 오류')
    monkeypatch.setattr(runs.runner, 'run', broken)

    runs.run_job(job(role=None))

    assert worker == ['started', 'flush', ('failed', runs.RUN_FAILED), 'flush'] and not held
    assert '원고 본문' not in caplog.text and 'RuntimeError' in caplog.text


def test_prompts_record_the_production_version_of_each_role_prompt():
    versions = {'story_context.answer': 4}
    client = SimpleNamespace(get_prompt=lambda name, label: SimpleNamespace(version=versions.get(name, 1)))

    used = runs._prompts(client, ['qa', 'review'])

    assert used['qa'] == {'source': 'langfuse', 'versions': {'story_context.answer': 4}}
    assert used['review']['versions'] == {'manuscript_review.mechanical': 1, 'manuscript_review.semantic': 1}



def test_observation_io_that_comes_back_as_json_text_is_parsed():
    from types import SimpleNamespace as N
    page = N(data=[N(name=store.ACCEPTED, trace_id='t', start_time=NOW, input='{"id": "a"}', output='{"status": "completed"}')], meta=N(cursor=None))
    client = N(api=N(observations=N(get_many=lambda **query: page if 'parse_io_as_json' not in query else pytest.fail('Langfuse v4는 parseIoAsJson을 거절한다'))))

    found = runs._observations(client, name=store.ACCEPTED)

    assert found[0].input == {'id': 'a'} and found[0].output == {'status': 'completed'}


def test_a_run_detail_reads_by_name_within_the_window_never_by_trace_alone(monkeypatch):
    queries = []

    def observations(client, **query):
        queries.append(query)
        return [accepted('v3', NOW - timedelta(days=3))] if query.get('name') == store.ACCEPTED else []
    monkeypatch.setattr(runs, '_observations', observations)
    monkeypatch.setattr(runs, '_client', lambda: SimpleNamespace(flush=lambda: None))

    assert runs.get_run('v3', NOW).status == 'failed'   # 접수만 있고 오래돼 워커 없음
    assert queries and all('name' in q and 'from_start_time' in q and 'trace_id' not in q for q in queries)   # trace만으로 거르면 Langfuse가 전 기간을 훑어 느리다(E2E)


def row(mode, case, status, metric='geval'):
    return {'run': 'r1', 'mode': mode, 'role': 'qa', 'case': case, 'rep': 0, 'metric': metric, 'value': 1.0 if status == 'scored' else None, 'status': status}


@pytest.mark.parametrize('modes, rows, status', [
    (['G'], [row('G', 'q1', 'unscored'), row('G', 'q2', 'unscored')], 'failed'),
    (['G'], [row('G', 'q1', 'unscored'), row('G', 'q2', 'scored')], 'completed'),
    (['G'], [row('G', 'q1', 'unscored'), row('G', 'q1', 'scored', 'answer_correct')], 'failed'),   # 진단만 채점된 것은 채점이 아니다
    (['G', 'N'], [row('G', 'q1', 'unscored'), row('N', 'n1', 'scored', 'evidence_recall')], 'failed'),
    (['P'], [row('P', 'p1', 'unscored'), row('P', 'p2', 'not_applicable')], 'failed'),
])
def test_a_run_with_a_mode_that_scored_nothing_fails_but_keeps_its_scores_and_summary(seen, worker, held, monkeypatch, modes, rows, status):
    monkeypatch.setattr(runs.runner, 'run', lambda run: (frame(rows), None, None))

    runs.run_job({**job(), 'modes': modes})

    assert [e[1] for e in worker if e[0] == 'scores'] == [len(rows)] and seen[-1].output['summary'] is not None and not held
    assert (status, runs.NOTHING_SCORED if status == 'failed' else None) in worker
