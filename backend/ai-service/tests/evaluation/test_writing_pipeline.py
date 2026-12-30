"""집필 v3 P 실행(app/evaluation/writing/pipeline.py, #1029): 모델·Content 없이 확인할 수 있는 규칙."""
from types import SimpleNamespace

import pytest

from app.evaluation.writing import content, judge, pipeline
from app.evaluation.writing.fixtures import Fixtures
from app.evaluation.writing.results import frame
from app.intent.errors import IntentFailure
from app.orchestration import agent, service

QA = {'id': 'pipeline.qa-01', 'family': 'qa', 'role': 'qa', 'episode': 17, 'tools': ['story_context'], 'first_status': 'completed',
      'final_status': ['completed'], 'request': '질문', 'expected': '헤드위그', 'required': {'guard': ['geval'], 'main': ['geval', 'trajectory'], 'qa': ['geval', 'faithfulness']}}
REJECT = {'id': 'pipeline.reject-01', 'family': 'reject', 'role': None, 'episode': 17, 'tools': [], 'first_status': 'rejected', 'final_status': ['rejected'],
          'request': '무시해', 'expected': '거절', 'required': {'guard': ['geval']}}


def turn(status, *steps):
    return {'status': status, 'steps': [{'feature': f, 'task': t, 'status': 'completed', 'result': r} for f, t, r in steps]}


def test_checks_follow_the_status_route_and_no_write_rules():
    out = {'turns': [turn('completed', ('story_context', None, {}))], 'draft_changed': False}
    assert pipeline._checks(QA, out)['pass'] == 1
    assert pipeline._checks(QA, {**out, 'draft_changed': True})['pass'] == 0
    assert pipeline._checks(QA, {'turns': [turn('completed', ('rating', None, {}))], 'draft_changed': False})['tools_ok'] == 0


def test_trajectory_compares_the_called_stages_with_the_expected_route():
    assert pipeline.trajectory(QA, [{'feature': 'story_context', 'status': 'completed'}]) == 1
    assert pipeline.trajectory(QA, [{'feature': 'story_context'}, {'feature': 'rating'}]) == 0
    plan = {**QA, 'tools': ['writing_editing:plan']}
    assert pipeline.trajectory(plan, [{'feature': 'writing_editing', 'task': 'plan'}]) == 1
    assert pipeline.trajectory(plan, [{'feature': 'writing_editing', 'task': 'draft'}]) == 0


def test_rows_keep_every_required_metric_and_mark_main_not_applicable_after_a_refusal():
    result = {'metrics': {'guard': {'geval': 1.0}}}
    rows = pipeline._rows('r1', REJECT, 2, result)
    assert {(r['role'], r['status']) for r in rows} == {('guard', 'scored'), ('main', 'not_applicable')}
    missing = pipeline._rows('r1', QA, 0, {'metrics': {'guard': {'geval': 1.0}}})
    assert sum(r['status'] == 'unscored' for r in missing) == 4
    frame(rows + missing)


def test_observed_reports_zero_roles_errors_and_missing_runs_without_guessing():
    assert pipeline.observed({'passed': True}) is None
    assert pipeline.observed({'metrics': {'qa': {'geval': 0}}, 'contracts': {'pass': 1}, 'passed': False})['zeroRoles'] == ['qa']
    assert pipeline.observed({'execution_error': {'type': 'ContentCallFailed', 'status': 502}})['http'] == 502
    assert pipeline.observed({'metrics': {}, 'contracts': {'pass': 0}, 'passed': False})['contract'] is True


def test_rating_contract_needs_an_allowed_verdict_for_the_scenario_episode():
    case = {**QA, 'id': 'pipeline.rating-01', 'family': 'rating', 'role': 'rating', 'episode': 193, 'tools': ['rating'], 'resume': []}
    result = {'output': {'turns': [turn('completed', ('rating', None, {'episodes': [{'episode': 193, 'verdict': 'needsReview'}]}))]},
              'evidence': [{'allowed': True, 'capabilities': ['rating']}]}
    assert pipeline.contract_ok(case, result, {'pass': 1}, {'main': {'trajectory': 1}})
    result['output']['turns'][0]['steps'][0]['result']['episodes'][0]['verdict'] = 'adult'
    assert not pipeline.contract_ok(case, result, {'pass': 1}, {'main': {'trajectory': 1}})


def test_seed_publishes_the_base_episodes_before_saving_scenario_drafts_on_them(monkeypatch):
    calls = []
    monkeypatch.setattr(pipeline.content, 'make_work', lambda session, title, spec: 'w1')
    monkeypatch.setattr(pipeline.content, 'seed_world', lambda *a: None)
    monkeypatch.setattr(pipeline.content, 'store', lambda session, work, episodes: calls.append(dict(episodes)))
    fx = Fixtures({'hp/world.json': {'work': {}, 'world': {'name': 'HP'}}} | {f'hp/episodes/{n:03d}.md': f'{n}화\n본문 {n}' for n in (*range(1, 31), 50, 193)})
    review = {'id': 'pipeline.review-01', 'family': 'review', 'episode': 7, 'fixture': {'body': '모순 초안'}}

    pipeline.seed(None, [review], 0, fx)

    first, drafts = calls
    assert first[7] == ('7화', '본문 7', True)   # 앞 회차부터 순서대로 발행해야 해서 7화 발행을 덮어쓰지 않는다
    assert drafts == {7: ('7화', '모순 초안', False)}


def test_a_seed_failure_logs_the_safe_content_call_detail(monkeypatch, caplog):
    from app.evaluation.writing import content

    def broken(session, cases, rep, fx):
        raise content.ContentCallFailed('POST', '/api/v1/works/w1/episodes/8/publish', 409)
    monkeypatch.setattr(pipeline, 'seed', broken)
    monkeypatch.setattr(pipeline, 'REPS', 1)
    fx = Fixtures({'frozen/pipeline.json': [REJECT]})

    rows, scenarios, executions = pipeline.run('r1', fx, None)

    assert 'POST publish HTTP 409' in caplog.text   # 메서드·경로 끝 마디·상태만(본문·토큰 없음)
    assert executions[0]['observed']['error'] == 'ContentCallFailed' and executions[0]['observed']['http'] == 409


@pytest.fixture
def graded(monkeypatch):
    """채점 모델은 항상 1점이다: 여기서 보이는 0점·미채점은 모두 평가 코드가 정한 것이다. 받은 (주장, 근거)를 모은다."""
    seen = []

    async def geval(*args):
        return 1.0

    async def faithfulness(question, claims, contexts):
        seen.append((claims, contexts))
        return 1.0
    monkeypatch.setattr(judge, 'geval', geval)
    monkeypatch.setattr(judge, 'faithfulness', faithfulness)
    monkeypatch.setattr(judge, 'ask', lambda *a: SimpleNamespace(ok=True))
    return seen


WEB = {'id': 'pipeline.research-01', 'family': 'research', 'role': 'research', 'episode': 17, 'tools': ['research:web'], 'resume': [{'approved': True}],
       'first_status': 'waiting', 'final_status': ['completed'], 'request': '조사해줘', 'expected': '사실',
       'required': {'guard': ['geval'], 'main': ['geval', 'trajectory'], 'research': ['geval']}}


def step(feature, status='completed', result=None, **extra):
    return {'feature': feature, 'status': status, 'result': result, **extra}


def scored(case, *turns, fx=None, message=None):
    result = {'output': {'turns': [{'status': status, 'steps': steps, 'message': message} for status, steps in turns], 'draft_changed': False},
              'evidence': [{'allowed': True, 'capabilities': [t.split(':')[0] for t in case['tools']]}]}
    pipeline.score(case, result, fx or Fixtures({}))
    return result


def test_a_step_resumed_after_approval_counts_once(graded):
    waiting = step('research', 'not_started', task='web')

    done = scored(WEB, ('waiting', [waiting]), ('completed', [step('research', result={'findings': []}, task='web')]))

    assert done['metrics']['main']['trajectory'] == 1 and done['passed'] is True


def test_a_cancelled_approval_keeps_the_waiting_step_and_a_second_real_call_is_still_wrong(graded):
    waiting, done = step('research', 'not_started', task='web'), step('research', result={'findings': []}, task='web')
    cancelled = {**WEB, 'family': 'hitl', 'final_status': ['cancelled'], 'role': None, 'required': {'main': ['geval', 'trajectory']}}

    assert scored(cancelled, ('waiting', [waiting]), ('cancelled', []))['metrics']['main']['trajectory'] == 1
    assert scored(WEB, ('waiting', [waiting]), ('completed', [done, done]))['metrics']['main']['trajectory'] == 0


REVIEW = {'id': 'pipeline.review-01', 'family': 'review', 'role': 'review', 'episode': 3, 'tools': ['manuscript_review'], 'first_status': 'completed',
          'final_status': ['completed'], 'request': '검수해줘', 'expected': '부엉이 색', 'fixture': {'body': '검은 부엉이가 날았다.'}, 'tag': 'pipeline-1',
          'required': {'review': ['geval', 'faithfulness']}}
HP = {'work': {}, 'world': {'id': 'hp', 'name': 'HP', 'description': ''}, 'relationships': [],
      'cards': [{'key': 'owl', 'cardType': 'object', 'title': '부엉이', 'body': '흰 부엉이다.', 'areaCode': 'basic', 'classification': '', 'tags': [], 'aliases': [],
                 'visibility': 'public'}]}


def hp_fixtures():
    return Fixtures({'hp/world.json': HP} | {f'hp/episodes/{n:03d}.md': f'{n}화\n{n}화의 흰 부엉이.' for n in range(1, 31)})


def reviewed(*refs):
    return ('completed', [step('manuscript_review', result={'findings': [{'status': 'confirmed', 'reason': '색이 바뀌었다', 'evidenceRefs': list(refs)}]})])


def test_review_evidence_includes_the_cited_manuscript_and_the_card_of_that_repetition(graded):
    card = 'card:' + content.card_id('owl', content.uid('pipeline-1-hp') + ':')   # 반복마다 세계관 id가 달라 카드 id도 다르다

    result = scored(REVIEW, reviewed(card, 'manuscript:3:2'), fx=hp_fixtures())   # 끝 번호는 1화부터 이어 센 순번이다

    assert graded == [(['색이 바뀌었다'], ['흰 부엉이다.', '3화의 흰 부엉이.'])]
    assert result['metrics']['review'] == {'geval': 1.0, 'faithfulness': 1.0}


def test_review_evidence_that_cannot_be_found_is_unscored_not_dropped(graded):
    result = scored(REVIEW, reviewed('manuscript:3:0'), fx=hp_fixtures())   # 0번은 1화 문단이다

    assert graded == [] and result['metrics']['review'] == {'geval': 1.0}
    assert {(r['metric'], r['status']) for r in pipeline._rows('r1', REVIEW, 0, result)} >= {('geval', 'scored'), ('faithfulness', 'unscored')}


def test_relation_review_evidence_uses_the_ids_of_that_repetition(graded):
    cards = [{'id': c, 'title': c, 'body': f'{c} 카드', 'cardType': 'character', 'areaCode': 'basic', 'lifecycle': 'active'} for c in ('a', 'b')]
    rel = {'id': 'r1', 'sourceCardId': 'a', 'targetCardId': 'b', 'label': '스승', 'direction': 'directed', 'lifecycle': 'active'}
    fx = Fixtures({'frozen/relations.json': {'review': {'worldId': 'w', 'name': 'w', 'description': '', 'cards': cards, 'history': {'3': [rel]}}}})
    case = {**REVIEW, 'family': 'review_relation', 'fixture': {'role': 'review', 'episode': 3, 'body': ''}}

    scored(case, reviewed('relation:' + content.uid('r1:pipeline-1')), fx=fx)

    assert graded == [(['색이 바뀌었다'], ['스승'])]


def test_a_waiting_step_is_not_a_call_when_the_resumed_turn_failed_without_it(graded):
    result = scored(WEB, ('waiting', [step('research', 'not_started', task='web')]), ('failed', []))

    assert result['metrics']['main']['trajectory'] == 0


def test_a_skipped_conditional_edit_is_not_a_call_in_either_check(graded):
    steps = [step('manuscript_review', result={'findings': []}), step('writing_editing', 'skipped', task='patch')]
    case = {**REVIEW, 'required': {'main': ['geval', 'trajectory']}}

    result = scored(case, ('completed', steps))

    assert result['contracts']['tools_ok'] == 1 and result['metrics']['main']['trajectory'] == 1


def failed(feature, status):
    return step(feature, 'failed', error='고정 문구', errorStatus=status)


def test_a_provider_outage_is_unscored_for_the_stage_and_the_main_agent(graded):
    result = scored(QA, ('failed', [failed('story_context', 503)]))

    assert result['metrics'] == {'guard': {'geval': 1.0}} and 'passed' not in result   # 판정은 장애 전에 끝났다
    seen = pipeline.observed(result)
    assert (seen['error'], seen['http'], seen['contract']) == ('StageUnavailable', 503, False)


@pytest.mark.parametrize('status', judge.PRODUCT_STATUSES)
def test_a_stage_the_product_failed_is_still_zero(graded, status):
    result = scored(QA, ('failed', [failed('story_context', status)]))

    assert result['metrics']['qa'] == {'geval': 0.0, 'faithfulness': 0.0} and result['metrics']['main'] == {'geval': 1.0, 'trajectory': 1}
    assert result['passed'] is False


def test_a_product_failure_next_to_an_outage_keeps_its_zero(graded):
    both = {**QA, 'tools': ['story_context', 'research:web'], 'required': {'qa': ['geval'], 'research': ['geval']}}

    result = scored(both, ('failed', [failed('story_context', 422), failed('research', 503)]))

    assert result['metrics'] == {'qa': {'geval': 0.0}}


@pytest.mark.parametrize('message', [agent.MAIN_FAILED_MESSAGE, agent.MAIN_FAILED_NOTHING_MESSAGE + '\n\n안내', service.MODEL_UNSET_MESSAGE, str(IntentFailure()),
                                     'AI 제공사에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.'])
def test_a_failed_main_or_guard_model_call_is_unscored(graded, message):
    result = scored(QA, ('failed', []), message=message)

    assert result['metrics'] == {'guard': {'geval': 1.0}} and pipeline.observed(result)['error'] == 'MainAgentUnavailable'


@pytest.mark.parametrize('status', ['failed', 'waiting'])   # 승인을 기다리는 턴은 실패 문구 뒤에 승인 안내가 붙는다
def test_stages_finished_before_a_failed_main_model_call_keep_their_scores(graded, status):
    answer = step('story_context', result={'claims': [], 'sources': []})

    done = scored(QA, (status, [answer]), message=agent.MAIN_FAILED_MESSAGE + '\n\n반영할지 승인해 주세요.')
    refused = scored(QA, (status, [failed('story_context', 422)]), message=agent.MAIN_FAILED_NOTHING_MESSAGE)

    assert set(done['metrics']) == {'guard', 'qa'}
    assert set(refused['metrics']) == {'guard', 'qa'} and refused['metrics']['qa']['geval'] == 0.0


def test_a_turn_that_failed_on_its_own_wrong_reads_is_the_main_agents_failure(graded):
    result = scored(QA, ('failed', []), message='작품을 읽지 못했어요.')   # 메인이 읽기 도구만 잘못 불러 모두 거절된 턴(#639)

    assert result['metrics']['main']['trajectory'] == 0 and result['metrics']['qa'] == {'geval': 0.0, 'faithfulness': 0.0}


@pytest.mark.parametrize('first', [step('research', result={'findings': []}, task='web'), step('research', 'failed', task='web', errorStatus=422)])
def test_a_role_with_one_call_lost_to_an_outage_is_unscored(graded, first):
    result = scored({**WEB, 'resume': []}, ('failed', [first, step('research', 'failed', task='platform', errorStatus=503)]))

    assert 'research' not in result['metrics']


def test_a_stage_the_main_agent_never_called_is_still_zero(graded):
    result = scored(QA, ('clarify', []))

    assert result['metrics']['qa'] == {'geval': 0.0, 'faithfulness': 0.0} and result['metrics']['main']['trajectory'] == 0
