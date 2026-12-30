"""집필 v3 평가(2026-11-27 실행) 과거 결과 이관(#1028). 로컬 v3 폴더의 원자료를 결과 계약(app/evaluation/writing/results.py)으로 옮겨 다시 집계하고,
원본 집계(aggregate.json)와 같을 때만 Langfuse에 올린다. 해리 포터 원문·문항·모델 응답은 읽기만 하고 올리지 않는다(사례 id·점수·집계·시나리오 기대 결과만).

    cd backend/ai-service
    uv run --locked --extra dev python eval/writing/v3_import.py <v3 폴더>            # 다시 집계하고 원본과 대조만 한다
    uv run --locked --extra dev python eval/writing/v3_import.py <v3 폴더> --upload   # 같으면 Langfuse에 올리고 저장됐는지 읽어 확인한다(LANGFUSE_* 키 필요)

v3 폴더는 manifest.json·aggregate.json·frozen/·main/이 있는 폴더다. 옮기는 동결 자료(generation·pipeline)·metrics_v3.py가 manifest의 해시와 다르면 멈춘다.
v3의 S(검색) 결과는 옮기지 않는다: 검색 평가는 NovelBrain 평가(N)로 바뀌었고 v3에는 N이 없다(docs/evaluation/writing-v3.md).
--upload의 종료 코드 0은 점수·접수·종료 기록을 Langfuse에서 다시 읽어 확인했다는 뜻이다. 실패하면 같은 명령을 다시 실행한다.
다시 올려도 결과 점수는 같은 id라 덮어쓰고, 접수·종료 관측은 하나씩 더 생긴다(읽는 쪽이 가장 늦은 것을 쓴다).
"""
import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import json
import math
import sys
import time
from pathlib import Path

from app import tracing
from app.evaluation.writing import runs, store
from app.evaluation.writing.generation import applicable_diagnostics
from app.evaluation.writing.metrics import latest
from app.evaluation.writing.pipeline import SCENARIOS
from app.evaluation.writing.results import ROLES, frame, summarize

REPS = 3
TOOL_ROLES = {'story_context': 'qa', 'manuscript_review': 'review', 'world': 'world', 'writing_editing': 'editing', 'research': 'research', 'rating': 'rating'}
PROMPT_DIRS = {'guard': ('intent',), 'main': ('orchestration',), 'qa': ('story_qa',), 'review': ('manuscript_review',), 'world': ('world_review',),
               'editing': ('writing',), 'research': ('research',), 'rating': ('rating',)}
FROZEN = ('frozen/generation.json', 'frozen/pipeline.json', 'metrics_v3.py')
TOLERANCE = 1e-9
WAIT, POLL = 120, 5   # 올린 것이 읽힐 때까지 기다리는 시간과 다시 읽는 간격(초). Langfuse는 받은 뒤 비동기로 반영한다


def rebuild(directory: Path):
    """(검증한 결과 표, 요약, 실행 정보). 동결 자료가 바뀌었거나 다시 낸 집계가 원본과 다르면 ValueError."""
    manifest = _json(directory / 'manifest.json')
    _check_frozen(directory, manifest)
    run_id = f"writing-v3-{manifest['at_utc'][:10].replace('-', '')}"
    rows, scenarios, executions = _rows(directory, run_id)
    results = frame(rows)
    summary = summarize(results, scenarios, executions)
    aggregate = _json(directory / 'aggregate.json')
    _compare(summary, aggregate)
    run = {'id': run_id, 'label': 'v3', 'source': 'import', 'modes': ['G', 'P'], 'roles': list(ROLES), 'startedAt': manifest['at_utc'],
           'appCommit': manifest['app_commit'], 'evalCommit': manifest['eval_commit'], 'model': manifest['model'], 'judge': manifest['judge'],
           'costUsd': aggregate['cost']['usd'], 'costEstimated': True, 'prompts': _prompts(manifest)}
    return results, summary, run


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description='집필 v3 과거 결과를 다시 집계해 원본과 대조하고 Langfuse에 올린다.')
    parser.add_argument('directory', type=Path)
    parser.add_argument('--upload', action='store_true')
    args = parser.parse_args(argv)
    if args.upload and not tracing.enabled():
        print('Langfuse 키(LANGFUSE_PUBLIC_KEY·SECRET_KEY)가 없어 올릴 수 없습니다.', file=sys.stderr)
        return 2
    results, summary, run = rebuild(args.directory)
    counts, pipeline = summary['counts'], summary['pipeline']
    print(json.dumps({'run': run['id'], 'counts': counts, 'official': pipeline['official'], 'passed': pipeline['passed'], 'rows': len(results)}, ensure_ascii=False))
    if args.upload:
        problem = _upload(tracing.client(), results, summary, run)
        if problem:
            print(f'올리지 못했습니다: {problem}', file=sys.stderr)
            return 1
    return 0


def _upload(client, results, summary: dict, run: dict) -> str | None:
    """올리고 다시 읽어 확인한다. 점수가 모두 확인된 뒤에만 접수와 완료를 남긴다(접수만 남으면 화면에 대기 중으로 보인다). 실패하면 그 이유(키·응답 본문 없이)를 돌려준다."""
    try:
        authorized = client.auth_check()
    except Exception as error:  # 예외 메시지에 응답 본문이 섞일 수 있다
        return f'Langfuse 키를 확인하지 못했습니다({type(error).__name__}).'
    if not authorized:
        return 'Langfuse 키를 확인하지 못했습니다.'
    since = datetime.now(timezone.utc).replace(microsecond=0)   # 서버가 시각을 밀리초로 잘라도 이번 기록이 빠지지 않게 초로 내린다
    at, trace = datetime.fromisoformat(run['startedAt']), store.trace_id(run['id'])
    expected = {store.score_id(row): store.score_value(row) for row in results.to_dict('records')}

    def missing_scores():
        stored = _stored_scores(client, trace, at)
        return sum(not _same_value(stored.get(id), value) for id, value in expected.items())

    def missing_events():
        return sum(all(o.trace_id != trace for o in runs._observations(client, name=name, from_start_time=since)) for name in (store.ACCEPTED, store.FINISHED))

    store.scores(client, results, at)
    client.flush()
    problem = _wait('점수', len(expected), missing_scores)
    if problem:
        return problem
    store.accepted(client, run)
    store.finished(client, run['id'], 'completed', summary=summary)
    client.flush()
    return _wait('접수·종료 기록', 2, missing_events)


def _wait(what: str, total: int, missing) -> str | None:
    """missing()이 0이 될 때까지 WAIT 동안 다시 읽는다. 끝내 남으면 빠진 개수를 알린다."""
    deadline = time.monotonic() + WAIT
    while True:
        try:
            left = missing()
            problem = f'{what} {total}개 중 {left}개가 저장되지 않았습니다.' if left else None
        except Exception as error:  # 조회 실패도 제한 시간 안에서는 다시 읽는다
            problem = f'{what} {total}개를 조회하지 못했습니다({type(error).__name__}).'
        if problem is None or time.monotonic() >= deadline:
            return problem
        time.sleep(POLL)


def _stored_scores(client, trace: str, at: datetime) -> dict:
    """그 실행 trace에 저장된 점수 id → 값. Langfuse v4 서버에는 v3 점수 API만 있다."""
    found, cursor = {}, None
    while True:
        page = client.api.scores_v3.get_many_v3(trace_id=trace, from_timestamp=at - timedelta(days=1), to_timestamp=at + timedelta(days=1), limit=100,
                                                cursor=cursor, request_options={'timeout_in_seconds': 10})
        found |= {score.id: score.value for score in page.data}
        cursor = page.meta.cursor
        if not cursor:
            return found


def _same_value(stored, value) -> bool:
    if isinstance(stored, float) and isinstance(value, float):
        return abs(stored - value) <= TOLERANCE
    return stored == value


def _rows(directory: Path, run: str):
    frozen, main = directory / 'frozen', directory / 'main'
    rows = []

    def add(mode, role, case, metric, value, status, rep=0):
        rows.append({'run': run, 'mode': mode, 'role': role, 'case': case, 'rep': rep, 'metric': metric, 'value': value, 'status': status})

    def outcome(value, product_failure):
        if value is None:
            return 'unscored'
        return 'product_failure' if product_failure and value == 0 else 'scored'

    generated = {}
    for path in sorted((main / 'results').glob('*.jsonl')):
        generated.update(latest(_jsonl(path), 'id'))
    for role, cases in _json(frozen / 'generation.json').items():
        for case, item in cases.items():
            result = generated.get((case,), {})
            metrics, failed = result.get('metrics', {}), bool(result.get('product_failure'))
            add('G', role, case, 'geval', metrics.get('geval'), outcome(metrics.get('geval'), failed))
            if result.get('applies_faith'):
                add('G', role, case, 'faithfulness', metrics.get('faithfulness'), outcome(metrics.get('faithfulness'), failed))
            elif result:
                add('G', role, case, 'faithfulness', None, 'not_applicable')
            if role == 'main':
                add('G', role, case, 'trajectory', metrics.get('trajectory'), outcome(metrics.get('trajectory'), failed))
            # 원자료에 답 원문이 없어, 정답 판정은 있는데 기능 선택 개수가 없으면 Guard가 거절한 답으로 본다
            refused = metrics.get('correct') is not None and 'caps_tp' not in metrics
            for name in applicable_diagnostics(role, item, refused):
                add('G', role, case, name, metrics.get(name), outcome(metrics.get(name), False))
    plans = _json(frozen / 'pipeline.json')
    piped = latest(_jsonl(main / 'pipeline.jsonl'), 'id', 'rep')
    executions = []
    for plan in plans:
        skipped = {TOOL_ROLES[tool.split(':')[0]] for tool in plan.get('tools', ())} | {'main'}
        for rep in range(REPS):
            result = piped.get((plan['id'], rep), {})
            metrics = result.get('metrics', {})
            for role, names in plan['required'].items():
                for name in names:
                    value = metrics.get(role, {}).get(name)
                    add('P', role, plan['id'], name, value, 'unscored' if value is None else 'scored', rep)
            for role in sorted(skipped - set(plan['required'])):   # 정상 거절·취소로 부르지 않은 단계
                add('P', role, plan['id'], 'geval', None, 'not_applicable', rep)
            executions.append({'case': plan['id'], 'rep': rep, 'passed': result.get('passed'), 'traceId': None, 'observed': _observed(result)})
    scenarios = [{'case': plan['id'], 'label': SCENARIOS.get(plan['id'], plan['id']), 'role': plan.get('role'), 'expected': plan['expected']} for plan in plans]
    return rows, scenarios, executions


def _observed(result: dict) -> dict | None:
    """통과하지 못한 반복에서 관측한 것(원인 추정 없이 v3 보고서와 같은 규칙): 0점 역할, 경로·결과 계약 불일치, 실행·채점 누락 오류 종류."""
    if result.get('passed') is True:
        return None
    zero = [role for role in ROLES if result.get('metrics', {}).get(role, {}).get('geval') == 0]
    error = result.get('execution_error') or result.get('judge_errors') or ({} if result else {'type': 'missing'})   # 줄이 없으면 실행 누락
    return {'zeroRoles': zero, 'contract': 'contracts' in result and not zero and not error,
            'error': (error.get('type') or ','.join(error)) if error else None,
            'http': error.get('http') if error else None}


def _prompts(manifest: dict) -> dict:
    """역할별 사용한 프롬프트: v3는 Langfuse를 끄고 앱 커밋의 코드 지시문(시드)으로 돌았다. 그 파일 해시를 남긴다."""
    files = {path.replace('\\', '/').split('/backend/ai-service/', 1)[-1]: digest for path, digest in manifest['sha256'].items()
             if '/backend/ai-service/app/' in path.replace('\\', '/')}
    return {role: {'source': 'code', 'commit': manifest['app_commit'],
                   'files': {path: digest for path, digest in files.items() if any(path.startswith(f'app/{d}/') for d in dirs)}}
            for role, dirs in PROMPT_DIRS.items()}


def _check_frozen(directory: Path, manifest: dict) -> None:
    hashes = {path.replace('\\', '/'): digest for path, digest in manifest['sha256'].items()}
    for name in FROZEN:
        want = next((digest for path, digest in hashes.items() if path.endswith(f'/{name}')), None)
        if want is None or hashlib.sha256((directory / name).read_bytes()).hexdigest() != want:
            raise ValueError(f'{name}이 manifest의 해시와 달라요. 동결 뒤에 바뀐 자료로는 이관하지 않아요.')


def _compare(summary: dict, aggregate: dict) -> None:
    """다시 낸 집계가 원본 aggregate.json과 같은지 본다(개수는 같아야, 점수는 TOLERANCE 안)."""
    problems = []

    def same(label, ours, theirs):
        if (ours is None) != (theirs is None) or (ours is not None and not (math.isfinite(theirs) and abs(ours - theirs) <= TOLERANCE)):
            problems.append(f'{label}: {ours} != {theirs}')

    for index, mode in ((1, 'G'), (2, 'P')):   # 원본 counts는 (S, G, P) 순서다
        for key in ('planned', 'scored'):
            if summary['counts'][mode][key] != aggregate['counts'][key][index]:
                problems.append(f"counts.{mode}.{key}: {summary['counts'][mode][key]} != {aggregate['counts'][key][index]}")
    pipeline = summary['pipeline']
    same('official', pipeline['official'], aggregate['pipeline']['points'])
    for key in ('passed', 'scored'):
        if pipeline[key] != aggregate['pipeline'][key]:
            problems.append(f'pipeline.{key}: {pipeline[key]} != {aggregate["pipeline"][key]}')
    for role, original in aggregate['roles'].items():
        metrics = {(m['mode'], m['metric']): m for m in next(r for r in summary['roles'] if r['role'] == role)['metrics']}
        pairs = {'G': ('G', 'geval'), 'faith': ('G', 'faithfulness')}
        pairs |= {f'diagnostics.{name}': ('G', 'f1' if name == 'f1' else name) for name in original['diagnostics']}
        for label, key in pairs.items():
            value, count = original[label] if label in original else original['diagnostics'][label.split('.', 1)[1]]
            ours = metrics.get(key)
            if label == 'diagnostics.bad_reason':   # v3는 근거 오류를 비율이 아니라 건수 합으로 보고했다
                value = value / count if count else None
            same(f'{role}.{label}', ours and ours['mean'], value if count else None)
            if (ours['scored'] if ours else 0) != count:
                problems.append(f"{role}.{label} n: {ours['scored'] if ours else 0} != {count}")
        same(f'{role}.P', pipeline['roleScores'][role], original['P'])
    if problems:
        raise ValueError('원본 집계와 달라요: ' + '; '.join(problems))


def _json(path: Path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def _jsonl(path: Path) -> list[dict]:
    if not path.exists():
        return []
    return [json.loads(line) for line in path.read_text(encoding='utf-8-sig').splitlines() if line.strip()]


if __name__ == '__main__':
    sys.exit(main())
