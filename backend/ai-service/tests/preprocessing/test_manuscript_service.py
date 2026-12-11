"""StoryFork 어댑터·교차 경계 회귀. 순수 추출 로직은 novelbrain/tests/extraction/."""
import pytest
from app.manuscript_extraction import service
from app.manuscript_extraction.models import EpisodeText
from app.novelbrain.models import Card as WorldCard
from app.simulation import service as simulation
from app.simulation.errors import SimulationFailure


def proposed():
    return {'mentions': [{'id': 'm1', 'name': '길동', 'kind': 'character', 'quote': '길동은 산을 넘을 계획이었다.'}],
            'statements': [{'id': 's1', 'kind': 'plan', 'certainty': 'intended', 'subjects': ['m1'], 'knowers': ['m1'],
                            'document': 'goal', 'occurredEpisode': None, 'knownFromEpisode': 1,
                            'quote': '길동은 산을 넘을 계획이었다.'}], 'relationships': []}


def person(i, name, quote, kind='character'):
    return {'id': i, 'name': name, 'kind': kind, 'quote': quote}


def claim(i, subject, quote, n, document='soul', kind='description'):
    """진술 하나(knowers 없음). 기본은 인물의 성격(soul) 묘사다."""
    return {'id': i, 'kind': kind, 'certainty': 'intended' if kind in ('plan', 'goal') else 'asserted', 'subjects': [subject], 'knowers': [],
            'document': document, 'occurredEpisode': None, 'knownFromEpisode': n, 'quote': quote}


def episode(mentions, statements=()):
    return {'mentions': mentions, 'statements': list(statements), 'relationships': []}


def build(monkeypatch, episodes, links=()):
    """{회차: (본문, 모델 출력)}을 추출·정체 정리·구성까지 돌려 (rows, identity, payload)를 돌려준다."""
    monkeypatch.setattr(service.agent, 'extract', lambda ep: episodes[ep.number][1])
    monkeypatch.setattr(service.agent, 'resolve', lambda rows: {'links': list(links)})
    rows = {n: service.extract(EpisodeText(number=n, title=f'{n}화', body=body)) for n, (body, _) in episodes.items()}
    identity = service.resolve(rows)
    return rows, identity, service.organize(identity, rows)


def test_extract_passes_a_regression_evaluations_instructions_and_model_to_the_agent_and_still_verifies(monkeypatch):
    """#824: 평가가 지정한 버전의 본문·모델은 agent로 가고, 결과는 production과 같은 원문 검증을 거친다. 평소 호출은 아무것도 넘기지 않는다."""
    seen = []
    monkeypatch.setattr(service.agent, 'extract', lambda ep, instructions=None, model=None: seen.append((instructions, model)) or proposed())
    episode = EpisodeText(number=1, title='계획', body='길동은 산을 넘을 계획이었다.')

    evaluated = service.extract(episode, '평가할 버전 본문', 'gpt-evaluated')
    service.extract(episode)

    assert seen == [('평가할 버전 본문', 'gpt-evaluated'), (None, None)]
    assert evaluated.statements[0].kind == 'plan' and evaluated.evidence[0].quote == '길동은 산을 넘을 계획이었다.'


def test_a_character_without_an_identity_statement_keeps_an_empty_body_that_the_simulation_check_reports(monkeypatch):
    quote, place = '치삼은 껄껄 웃었다.', '선술집은 비어 있었다.'
    data = episode([person('m1', '치삼', quote), person('m2', '선술집', place, 'location')], [claim('s1', 'm1', quote, 1)])
    _, _, payload = build(monkeypatch, {1: (f'{quote}\n{place}', data)})
    cards = {c.title: c for c in payload.cards}
    # 이름으로 채우면 시뮬레이션 필수 문서 검사를 통과해 빈 문서가 가려진다. 인물이 아닌 카드는 확정 때 본문이 필수라 이름을 그대로 둔다.
    assert (cards['치삼'].body, cards['선술집'].body) == ('', '선술집')
    world = {'c1': WorldCard(id='c1', cardType='character', title='치삼', text=cards['치삼'].body, soul=cards['치삼'].characterDocs.soul)}
    with pytest.raises(SimulationFailure, match=r'IDENTITY\.md') as error:
        simulation._filled(['c1'], world, {})
    assert 'SOUL.md' not in str(error.value)
