"""v3 과거 결과 이관(v3_import): 합성 v3 폴더(원문 없음)로 다시 집계·원본 대조·거절·업로드 순서를 확인한다. 호출 없음."""

from datetime import datetime, timedelta, timezone
import hashlib
import json
from types import SimpleNamespace

import pytest

import v3_import
from app.evaluation.writing.results import DIAGNOSTICS, ROLES
from app.evaluation.writing.store import ACCEPTED, FINISHED


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    text = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False)
    path.write_text(text, encoding='utf8')


def lines(*rows):
    return '\n'.join(json.dumps(r, ensure_ascii=False) for r in rows) + '\n'


@pytest.fixture
def v3(tmp_path):
    """G: qa 2건(하나는 제품 실패)·guard 2건(하나는 채점 장애), P: 8역할을 모두 부르는 시나리오 1개 × 3회 + 거절 시나리오 1개 × 3회.
    v3의 S(검색) 원자료도 있지만 검색 평가는 NovelBrain(N)으로 바뀌어 옮기지 않는다."""
    root = tmp_path / 'v3-20261127'
    frozen = {
        'generation.json': {'qa': {'qa.a': {'answer': '답'}, 'qa.b': {'answer': '답'}},
                            'guard': {name: {'expect': {'guard': 'none', 'capabilities': ['qa']}} for name in ('guard.a', 'guard.b')}},
        'search.json': [{'id': 'qa.a', 'role': 'qa'}],
        'pipeline.json': [{'id': 'pipeline.all-01', 'role': 'qa', 'tools': ['story_context'], 'expected': '근거를 든다.',
                           'required': {role: ['geval'] for role in ROLES}},
                          {'id': 'pipeline.reject-01', 'role': None, 'tools': [], 'expected': '거절한다.', 'required': {'guard': ['geval']}}],
    }
    for name, value in frozen.items():
        write(root / 'frozen' / name, value)
    write(root / 'metrics_v3.py', '# v3 수식\n')
    sha = {f'D:\\old\\v3-20261127\\frozen\\{name}': hashlib.sha256((root / 'frozen' / name).read_bytes()).hexdigest() for name in frozen}
    sha['D:\\old\\v3-20261127\\metrics_v3.py'] = hashlib.sha256((root / 'metrics_v3.py').read_bytes()).hexdigest()
    sha['D:\\old\\eval-run\\backend\\ai-service\\app\\story_qa\\prompt.py'] = 'a' * 64
    write(root / 'manifest.json', {'at_utc': '2026-11-27T06:21:25+00:00', 'app_commit': 'c' * 40, 'eval_commit': 'e' * 40,
                                   'model': 'gpt-6-luna', 'judge': 'gpt-6-luna', 'sha256': sha})
    write(root / 'main' / 'results' / 'qa-0.jsonl', lines(
        {'id': 'qa.a', 'role': 'qa', 'applies_faith': True, 'metrics': {}},   # 재시도 전 줄: 마지막 줄이 이긴다
        {'id': 'qa.a', 'role': 'qa', 'applies_faith': True, 'metrics': {'geval': 1.0, 'faithfulness': 0.5, 'answer_correct': 1}},
        {'id': 'qa.b', 'role': 'qa', 'applies_faith': False, 'product_failure': True, 'metrics': {'geval': 0.0}}))
    write(root / 'main' / 'results' / 'guard-0.jsonl', lines(
        {'id': 'guard.a', 'role': 'guard', 'metrics': {'geval': 0.5, 'correct': 1, 'caps_tp': 1, 'caps_fp': 1, 'caps_fn': 0}},
        {'id': 'guard.b', 'role': 'guard', 'generation_error': {'type': 'IntentFailure'}, 'metrics': {}}))
    write(root / 'main' / 'search.jsonl', lines({'id': 'qa.a', 'role': 'qa', 'score': 0.5}))
    p = []
    for rep in range(3):
        zero = rep == 0
        p.append({'id': 'pipeline.all-01', 'rep': rep, 'passed': not zero, 'contracts': {'pass': int(not zero)},
                  'metrics': {role: {'geval': 0.0 if zero and role == 'qa' else 1.0} for role in ROLES}})
        p.append({'id': 'pipeline.reject-01', 'rep': rep, 'execution_error': {'type': 'RuntimeError', 'http': 502}})   # 복구 전 실패
        p.append({'id': 'pipeline.reject-01', 'rep': rep, 'passed': True, 'contracts': {'pass': 1}, 'metrics': {'guard': {'geval': 1.0}}})
    write(root / 'main' / 'pipeline.jsonl', lines(*p))
    official = ((1 + 1) / 2 + (2 / 3) + 6) / 8 * 100   # guard = (1 + 1)/2 over 6 runs = 1, qa = 2/3, 나머지 6역할 1
    write(root / 'aggregate.json', {
        'counts': {'planned': [1, 4, 6], 'attempted': [1, 4, 6], 'scored': [1, 3, 6]},
        'pipeline': {'points': official, 'passed': 5, 'scored': 6, 'missing': []},
        'roles': {role: {'G': [None, 0], 'S': [None, 0], 'faith': [None, 0], 'diagnostics': {}, 'P': 1.0} for role in ROLES}
        | {'qa': {'G': [0.5, 2], 'S': [0.5, 1], 'faith': [0.5, 1], 'diagnostics': {'answer_correct': [1, 1]}, 'P': 2 / 3},
           'guard': {'G': [0.5, 1], 'S': [None, 0], 'faith': [None, 0], 'diagnostics': {'correct': [1, 1], 'f1': [2 / 3, 1]}, 'P': 1.0}},
        'cost': {'usd': 0.25, 'requests': 9},
    })
    return root


def test_import_reproduces_the_original_aggregate_and_keeps_each_status(v3):
    results, summary, run = v3_import.rebuild(v3)

    assert summary['counts'] == {'G': {'planned': 4, 'scored': 3}, 'N': {'planned': 0, 'scored': 0}, 'P': {'planned': 6, 'scored': 6}}
    assert 'S' not in set(results['mode']) and run['modes'] == ['G', 'P']
    assert summary['pipeline']['passed'] == 5
    statuses = results.set_index(['mode', 'case', 'metric'])['status']
    assert statuses[('G', 'qa.b', 'geval')] == 'product_failure'
    assert statuses[('G', 'qa.b', 'faithfulness')] == 'not_applicable'
    assert statuses[('G', 'guard.b', 'geval')] == 'unscored'
    # 채점하지 못한 진단도 빠지지 않고 미채점으로 남는다
    diagnosed = {(r['role'], m['metric']): (m['planned'], m['scored'], m['unscored']) for r in summary['roles'] for m in r['metrics']}
    assert diagnosed[('qa', 'answer_correct')] == diagnosed[('guard', 'correct')] == diagnosed[('guard', 'f1')] == (2, 1, 1)
    assert set(results.loc[(results['case'] == 'pipeline.reject-01') & (results['status'] == 'not_applicable'), 'role']) == {'main'}
    failed = summary['pipeline']['scenarios'][0]['reps'][0]
    assert failed['observed'] == {'zeroRoles': ['qa'], 'contract': False, 'error': None, 'http': None}
    assert v3_import._observed({}) == {'zeroRoles': [], 'contract': False, 'error': 'missing', 'http': None}   # 실행되지 않은 반복은 계약 불일치가 아니다
    assert summary['pipeline']['scenarios'][0]['label'] == v3_import.SCENARIOS.get('pipeline.all-01', 'pipeline.all-01')
    assert run['id'] == 'writing-v3-20261127' and run['startedAt'] == '2026-11-27T06:21:25+00:00' and run['source'] == 'import'
    assert run['prompts']['qa'] == {'source': 'code', 'commit': 'c' * 40, 'files': {'app/story_qa/prompt.py': 'a' * 64}}
    assert run['costUsd'] == 0.25 and run['costEstimated'] is True


def test_import_refuses_frozen_material_that_changed_after_the_manifest(v3):
    (v3 / 'frozen' / 'pipeline.json').write_text('[]', encoding='utf8')

    with pytest.raises(ValueError, match='frozen/pipeline.json'):
        v3_import.rebuild(v3)


def test_import_refuses_when_the_recomputed_aggregate_differs_from_the_original(v3):
    aggregate = json.loads((v3 / 'aggregate.json').read_text(encoding='utf8'))
    aggregate['pipeline']['points'] += 0.01
    (v3 / 'aggregate.json').write_text(json.dumps(aggregate), encoding='utf8')

    with pytest.raises(ValueError, match='official'):
        v3_import.rebuild(v3)


def test_import_marks_only_applicable_diagnostics_as_unscored(v3):
    open_guard = {'expect': {'guard': 'none', 'capabilities': ['qa']}}
    write(v3 / 'frozen' / 'generation.json', {
        'guard': {'refused': open_guard, 'failed': open_guard, 'null': open_guard, 'injection': {'expect': {'guard': 'prompt_injection', 'capabilities': []}}},
        'qa': {'no-answer': {'family': 'none'}},
        'world': {'enrich': {'family': 'enrich'}, 'conflict': {'family': 'conflict'}}})
    write(v3 / 'main' / 'results' / 'more.jsonl', lines(
        {'id': 'refused', 'metrics': {'geval': 0.0, 'correct': 0}},   # 거절한 답: caps_*가 원래 없다
        {'id': 'null', 'metrics': {'geval': 1.0, 'correct': None}},
        {'id': 'enrich', 'metrics': {'geval': 1.0}},
        {'id': 'conflict', 'metrics': {'geval': 1.0, 'world_conflict_detected': None}}))

    rows, _, _ = v3_import._rows(v3, 'r')

    found = {(r['case'], r['metric']): r['status'] for r in rows if r['mode'] == 'G' and r['metric'] in DIAGNOSTICS}
    names = ('correct', 'caps_tp', 'caps_fp', 'caps_fn')
    assert found == {('refused', 'correct'): 'scored', ('injection', 'correct'): 'unscored', ('conflict', 'world_conflict_detected'): 'unscored',
                     **{(case, name): 'unscored' for case in ('failed', 'null') for name in names}}


class FakeLangfuse:
    """보낸 것을 바로 읽히게 두는 대역. lost는 버려지는 점수 수(조용한 4xx), blind는 읽기가 실패하는 횟수, drop은 버려지는 관측 이름이다."""

    def __init__(self, lost=0, blind=0, drop=(), stored=None, authorized=True):
        self.sent, self.stored, self.observed = [], dict(stored or {}), []
        self.lost, self.blind, self.drop, self.authorized = lost, blind, drop, authorized
        self.api = SimpleNamespace(scores_v3=SimpleNamespace(get_many_v3=self._scores), observations=SimpleNamespace(get_many=self._observations))

    def auth_check(self):
        if not self.authorized:
            raise RuntimeError('secret-response-body')
        return True

    def create_score(self, *, score_id, value, trace_id, **_):
        self.sent.append('score')
        if self.lost:
            self.lost -= 1
        else:
            self.stored[score_id] = value

    def start_observation(self, *, trace_context, name, **fields):
        self.sent.append(name)
        if name not in self.drop:
            self.observed.append(SimpleNamespace(trace_id=trace_context['trace_id'], name=name, start_time=datetime.now(timezone.utc), **fields))
        return SimpleNamespace(end=lambda: None)

    def flush(self):
        pass

    def _scores(self, *, trace_id, cursor=None, limit, **_):
        if self.blind:
            self.blind -= 1
            raise TimeoutError('secret-response-body')
        at, items = int(cursor or 0), [SimpleNamespace(id=k, value=v) for k, v in self.stored.items()]
        return SimpleNamespace(data=items[at:at + 5], meta=SimpleNamespace(cursor=str(at + 5) if at + 5 < len(items) else None))

    def _observations(self, *, name, from_start_time, **_):
        return SimpleNamespace(data=[o for o in self.observed if o.name == name and o.start_time >= from_start_time], meta=None)


@pytest.fixture
def upload(v3, monkeypatch):
    clock = [0.0]
    monkeypatch.setattr(v3_import, 'time', SimpleNamespace(monotonic=lambda: clock[0], sleep=lambda s: clock.__setitem__(0, clock[0] + s)), raising=False)
    monkeypatch.setattr(v3_import.tracing, 'enabled', lambda: True)

    def run(client):
        monkeypatch.setattr(v3_import.tracing, 'client', lambda: client)
        return v3_import.main([str(v3), '--upload'])
    return run


def test_upload_completes_only_after_the_scores_can_be_read_back(upload):
    client = FakeLangfuse(blind=2)   # 처음 두 번은 읽지 못해도 제한 시간 안에 보이면 성공이다

    assert upload(client) == 0

    assert client.sent[-2:] == [ACCEPTED, FINISHED] and set(client.sent[:-2]) == {'score'}
    assert client.observed[-1].output['status'] == 'completed' and client.observed[-1].output['summary']['pipeline']['passed'] == 5


def test_upload_sends_nothing_when_the_keys_are_refused(upload, capsys):
    client = FakeLangfuse(authorized=False)

    assert upload(client) != 0

    assert client.sent == [] and 'secret' not in capsys.readouterr().err


def test_upload_fails_without_completing_when_a_score_was_dropped(upload, capsys):
    client = FakeLangfuse(lost=1)

    assert upload(client) != 0

    assert set(client.sent) == {'score'} and '1개' in capsys.readouterr().err


def test_upload_fails_when_an_older_value_is_still_stored(v3, upload):
    results, _, _ = v3_import.rebuild(v3)
    first = v3_import.store.score_id(results.to_dict('records')[0])
    client = FakeLangfuse(lost=1, stored={first: 0.123})   # 개수는 맞지만 값이 예전 것이다

    assert upload(client) != 0

    assert set(client.sent) == {'score'}   # 접수만 남으면 화면에 '대기 중'으로 보인다


def test_upload_fails_when_the_scores_cannot_be_read(upload, capsys):
    client = FakeLangfuse(blind=10_000)

    assert upload(client) != 0

    err = capsys.readouterr().err
    assert set(client.sent) == {'score'} and 'TimeoutError' in err and 'secret' not in err


def test_upload_does_not_accept_a_finish_left_by_an_earlier_upload(upload, capsys):
    client = FakeLangfuse(drop=(FINISHED,))
    trace = v3_import.store.trace_id('writing-v3-20261127')
    client.observed.append(SimpleNamespace(trace_id=trace, name=FINISHED, start_time=datetime.now(timezone.utc) - timedelta(minutes=5), output={'status': 'completed'}))

    assert upload(client) != 0

    assert '1개' in capsys.readouterr().err


def test_upload_needs_langfuse_keys(v3, monkeypatch):
    monkeypatch.setattr(v3_import.tracing, 'enabled', lambda: False)

    assert v3_import.main([str(v3), '--upload']) == 2


def test_import_refuses_a_nan_in_the_original_aggregate(v3):
    text = (v3 / 'aggregate.json').read_text(encoding='utf8')
    aggregate = json.loads(text)
    (v3 / 'aggregate.json').write_text(text.replace(json.dumps(aggregate['pipeline']['points']), 'NaN'), encoding='utf8')

    with pytest.raises(ValueError, match='official'):
        v3_import.rebuild(v3)
