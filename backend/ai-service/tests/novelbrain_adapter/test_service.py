import json

import pytest

from app.story_qa.models import Excerpt
from app.novelbrain import service as novelbrain
from app.novelbrain.models import Card, Relation, WorldSnapshot
from app.novelbrain.service import context, recall
from traced import named, shown

KAEL = Card(id='kael', cardType='character', title='카엘', text='성문 수비대장이다.', soul='말투는 건조하고 짧다.', goal='리라의 오빠다.',
            episodes={1: '1화: 성문에서 리라를 만났다.', 3: '3화: 왕의 비밀을 알게 되었다.'}, revealFromEpisode=1)
LIRA = Card(id='lira', cardType='character', title='리라', text='마법사 견습생이다.', soul='활달하게 말한다.',
            goal='카엘의 동생이다. 왕의 사생아라는 비밀이 있다.', episodes={2: '2화: 비밀 문서를 훔쳤다.'}, revealFromEpisode=1)
SERA = Card(id='sera', cardType='character', title='세라', text='떠돌이 상인이다.', soul='능글맞게 말한다.', goal='리라와 거래한다.',
            revealFromEpisode=2)
GATE = Card(id='gate', cardType='location', title='성문', text='북쪽 성문이다. 밤에는 닫힌다.')
CROWN = Card(id='crown', cardType='object', title='왕관', text='왕의 비밀과 얽힌 왕관이다.', revealFromEpisode=5)
RELATIONS = [Relation(id='r-kl', source='kael', target='lira', label='남매', direction='symmetric'),
             Relation(id='r-kg', source='kael', target='gate', label='근무지', direction='directed'),
             Relation(id='r-ls', source='lira', target='sera', label='거래', direction='directed'),
             Relation(id='r-lc', source='lira', target='crown', label='훔침', direction='directed')]
WORLD = WorldSnapshot(worldId='w1', episode=2, cards=[KAEL, LIRA, SERA, GATE, CROWN], relations=RELATIONS)
M1 = Excerpt(id='m1', episode=1, quote='카엘이 성문 앞에서 리라를 불러 세웠다.')
M2 = Excerpt(id='m2', episode=2, quote='리라가 비밀 문서를 품에 숨겼다.')
M3 = Excerpt(id='m3', episode=3, quote='카엘은 왕의 비밀을 알아챘다.')
QUERY = '세라와 리라는 왕의 비밀을 아는가'
FOREST = Card(id='forest', cardType='location', title='검은 숲', text='마을 서쪽의 어두운 숲이다.')
FEAST = Card(id='feast', cardType='event', title='연회', text='왕궁에서 열린 연회다.')
RECALL_WORLD = WORLD.model_copy(update={'cards': [*WORLD.cards, FOREST, FEAST]})


def _small_cosine_world(*blank):
    return WorldSnapshot(worldId='small', episode=2, cards=[
        *blank,
        Card(id='a', cardType='location', title='가', text='plain'),
        Card(id='b', cardType='location', title='나', text='next'),
        Card(id='c', cardType='location', title='다', text='best'),
    ], relations=[Relation(id='r', source='a', target='b', label='동료', body='mid')])


def _cosine_vector(text):
    if text.startswith('query:') or 'best' in text:
        return [1.0, 0.0]
    if 'next' in text:
        return [3.0, 4.0]
    if 'mid' in text:
        return [1.0, 2.0]
    return [0.0, 1.0]


@pytest.mark.parametrize(('error', 'status', 'message'), [
    (RuntimeError('encoding failed'), 503, '로컬 원고 임베딩을 실행할 수 없습니다.'),
    (ValueError('too long'), 422, '원고 임베딩 입력 한도 초과'),
])
def test_stage_3_reports_encoder_failures_and_does_not_fall_back_to_bm25(monkeypatch, fake_encoder, error, status, message):
    from app.story_qa.errors import StoryQaFailure

    encoder = fake_encoder()
    monkeypatch.setattr(encoder, 'encode', lambda texts: (_ for _ in ()).throw(error))

    with pytest.raises(StoryQaFailure, match=message) as failure:
        recall(RECALL_WORLD, 'kael', 2, '카엘 성문', manuscript=[M1], k=100)
    assert failure.value.status == status


def test_stage_3_reports_tokenizer_encode_value_error_as_422(monkeypatch, fake_encoder):
    from app.story_qa.errors import StoryQaFailure

    encoder = fake_encoder()
    monkeypatch.setattr(encoder.tokenizer, 'encode', lambda text: (_ for _ in ()).throw(ValueError('too long')))

    with pytest.raises(StoryQaFailure, match='원고 임베딩 입력 한도 초과') as failure:
        recall(RECALL_WORLD, 'kael', 2, '카엘 성문', manuscript=[M1], k=100)
    assert failure.value.status == 422


def test_stage_3_reports_a_missing_model_directory(monkeypatch):
    from app.story_qa import service as story_qa
    from app.story_qa.errors import StoryQaFailure

    monkeypatch.delenv('MANUSCRIPT_EMBEDDING_MODEL_DIR', raising=False)
    story_qa.get_encoder.cache_clear()
    with pytest.raises(StoryQaFailure, match='로컬 원고 임베딩을 실행할 수 없습니다.') as failure:
        recall(RECALL_WORLD, 'kael', 2, '카엘 성문', k=100)
    assert failure.value.status == 503



def test_recall_traces_its_question_and_only_the_ids_scores_and_card_titles_of_what_it_found(spans, fake_encoder):
    fake_encoder()
    result = recall(WORLD, 'kael', 2, QUERY, stage=3, manuscript=[M1, M2], k=100)

    [span] = named(spans, 'novelbrain.recall')
    traced = shown(span, 'output')
    by_ref = {e['ref']: e for e in traced['recalled']}
    assert span.attributes['langfuse.observation.type'] == 'retriever'
    assert shown(span, 'input') == {'actor_id': 'kael', 'episode': 2, 'stage': 3, 'query': QUERY}
    assert traced['count'] == len(result.items) and [(e['ref'], e['score']) for e in traced['recalled']] == [(i.ref, i.score) for i in result.items]
    assert {k: v for k, v in by_ref['card:lira#identity'].items() if k != 'score'} == {'ref': 'card:lira#identity', 'card_id': 'lira', 'title': '리라'}
    assert set(by_ref['relation:r-kl']) == set(by_ref['manuscript:m1']) == {'ref', 'score'}  # 카드가 아닌 항목은 id와 점수뿐이다
    assert not [i.text for i in result.items if i.text in str(traced)]  # 카드·관계·원고 본문은 남기지 않는다


def test_recall_for_the_narrator_traces_no_actor_and_names_a_plain_card_by_its_title(spans):
    recall(WORLD, None, 2, '카엘이 성문에서 뭘 했나', stage=0, k=100)

    [span] = named(spans, 'novelbrain.recall')
    gate = next(e for e in shown(span, 'output')['recalled'] if e['ref'] == 'card:gate')
    assert shown(span, 'input') == {'actor_id': None, 'episode': 2, 'stage': 0, 'query': '카엘이 성문에서 뭘 했나'}
    assert (gate['card_id'], gate['title']) == ('gate', '성문')


def test_recall_traces_only_the_first_500_characters_of_the_query(spans):
    recall(WORLD, None, 2, '카엘 ' * 300, stage=0)

    [span] = named(spans, 'novelbrain.recall')
    assert shown(span, 'input')['query'] == ('카엘 ' * 300)[:500]


def test_a_failed_recall_marks_its_span_as_an_error_and_still_raises(spans):
    with pytest.raises(ValueError):
        recall(WORLD, 'nobody', 2, '카엘')

    [span] = named(spans, 'novelbrain.recall')
    assert (span.attributes['langfuse.observation.level'], span.attributes['langfuse.observation.status_message']) == ('ERROR', 'ValueError')
    assert 'langfuse.observation.output' not in span.attributes


def test_context_keeps_a_large_world_inside_the_budget_and_a_small_world_whole(monkeypatch, fake_encoder):
    from app.content_mcp import service as content_mcp
    from app.novelbrain.service import episode_settings

    fake_encoder()
    who = Card(id='who', cardType='character', title='흰할만', text='주인공.', episodes={1: '1화의 약속', 200: '200화의 배신'}, revealFromEpisode=1)
    ally = Card(id='ally', cardType='character', title='나루', text='흰할만의 동료', revealFromEpisode=1)
    later = Card(id='later', cardType='location', title='나중', text='SPOILER_FUTURE_CARD', revealFromEpisode=200)
    pads = [Card(id=f'pad{i}', cardType='location', title=f'빈{i}', text='무관한 설정. ' + ('가' * 2000)) for i in range(40)]
    world = WorldSnapshot(worldId='w', episode=3, cards=[who, ally, later, *pads],
                          relations=[Relation(id='rw', source='who', target='ally', label='동료'),
                                     Relation(id='rlater', source='who', target='later', label='간다')])
    hit = '흰할만이 웃었다. ' + ('가' * 700)
    rows = [{'number': 2, 'versionId': 'v2', 'title': '2화', 'body': hit},
            {'number': 9, 'versionId': 'v9', 'title': '9화', 'body': '9화 초안이 아닌 발행본의 배신'}]
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: rows if tool == 'work_manuscript_read' else [])
    fitted = context('bulk-work', 3, '흰할만', 60_000, world=world, manuscripts='word')
    assert fitted is not None
    settings, excerpts, gaps, info = fitted
    blob = json.dumps({'settings': settings, 'excerpts': excerpts}, ensure_ascii=False)
    refs = {item['ref'] for item in settings}
    assert len(blob) <= 60_000 and 'card:who' in refs and 'relation:rw' in refs and 'card:later' not in refs
    assert any('흰할만이 웃었다' in item['text'] for item in excerpts)
    assert all('200화의 배신' not in item['text'] and 'SPOILER_FUTURE_CARD' not in item['text'] for item in settings)
    assert all(item['episode'] <= 3 and '배신' not in item['text'] for item in excerpts) and gaps and info['published'] == 1

    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: [] if tool == 'work_manuscript_read' else [])
    small = context('small-work', 2, '카엘', 60_000, world=WORLD)
    assert small is not None and {item['ref'] for item in small[0]} == {item['ref'] for item in episode_settings(WORLD, 2)} and small[2] == []


def _found(*excerpts):
    from app.retrieval.models import RetrievalResult

    return RetrievalResult(status='found', excerpts=list(excerpts), gaps=[], steps=[],
                           coverage={'expected': [{'number': item.episode, 'versionId': 'v'} for item in excerpts],
                                     'withVerifiedExcerpt': [], 'withoutVerifiedExcerpt': []})


def test_context_uses_retrieval_excerpts_when_a_scope_token_is_present(monkeypatch):
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval

    calls, reads = [], []

    def retrieve(scope, question):
        calls.append((scope.scopeToken, question))
        return _found(Excerpt(id='old', episode=2, quote='2화 문장'), Excerpt(id='now', episode=3, quote='카엘은 왔다.'),
                      Excerpt(id='later', episode=9, quote='나중 회차'), Excerpt(id='set', episode=3, quote='설정 문장', kind='setting'))

    monkeypatch.setattr(retrieval, 'retrieve', retrieve)
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: reads.append(tool) or [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('w', 3, '이어서 써줘', 60_000, scope={'scopeToken': 'tok'})
    assert calls == [('tok', '이어서 써줘')] and reads == [] and fitted is not None
    texts = [item['text'] for item in fitted[1]]
    assert '카엘은 왔다.' in texts and '나중 회차' not in texts and '설정 문장' not in texts
    assert all(item['ref'].startswith('manuscript:') and item['episode'] <= 3 for item in fitted[1])


def test_context_pins_the_latest_in_range_excerpt_when_search_fills_the_budget(monkeypatch):
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval

    monkeypatch.setattr(retrieval, 'retrieve', lambda scope, question: _found(
        Excerpt(id='old', episode=2, quote='2화 문장'), Excerpt(id='now', episode=3, quote='카엘은 왔다.')))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    measure = lambda chosen, picked: 'x' * (10 if len(picked) <= 1 else 10_000)  # noqa: E731
    fitted = context('w', 3, '이어서 써줘', 100, world=None, measure=measure, scope={'scopeToken': 'tok'}, tail=True)
    assert fitted is not None and [item['text'] for item in fitted[1]] == ['카엘은 왔다.']
    plain = context('w', 3, '이어서 써줘', 100, world=None, measure=measure, scope={'scopeToken': 'tok'})
    assert plain is not None and [item['text'] for item in plain[1]] == ['2화 문장']  # anchor가 없으면 검색 순서 그대로다


def test_context_ranks_without_the_graph_but_keeps_relations(monkeypatch, fake_encoder):
    # 작가 경로에는 그래프 대신 E5를 사용한다(DEC-63).
    from app.novelbrain import service

    fake_encoder()
    import novelbrain.core as nb_core
    monkeypatch.setattr(nb_core, '_graph', lambda *args: (_ for _ in ()).throw(AssertionError('context는 PPR을 쓰지 않는다')))
    settings = service.episode_settings(WORLD, 2)
    order = service._ranked(WORLD, 2, '카엘', settings, [{'ref': 'manuscript:1:0', 'type': 'manuscript', 'title': '1화', 'text': '카엘이 왔다.', 'episode': 1}])
    refs = [item['ref'] for item in order]
    assert 'manuscript:1:0' in refs and any(r.startswith('relation:') for r in refs) and any(r.startswith('card:') for r in refs)


@pytest.mark.parametrize(('error', 'status', 'message'), [
    (RuntimeError('encoding failed'), 503, '로컬 원고 임베딩을 실행할 수 없습니다.'),
    (ValueError('too long'), 422, '원고 임베딩 입력 한도 초과'),
])
def test_ranked_reports_encoder_failures(monkeypatch, fake_encoder, error, status, message):
    from app.novelbrain import service
    from app.story_qa.errors import StoryQaFailure

    encoder = fake_encoder()
    monkeypatch.setattr(encoder, 'encode', lambda texts: (_ for _ in ()).throw(error))
    with pytest.raises(StoryQaFailure, match=message) as failure:
        service._ranked(WORLD, 2, '질문', service.episode_settings(WORLD, 2), [])
    assert failure.value.status == status


def test_ranked_reports_missing_model_directory(monkeypatch):
    from app.novelbrain import service
    from app.story_qa import service as story_qa
    from app.story_qa.errors import StoryQaFailure

    monkeypatch.delenv('MANUSCRIPT_EMBEDDING_MODEL_DIR', raising=False)
    story_qa.get_encoder.cache_clear()
    with pytest.raises(StoryQaFailure, match='로컬 원고 임베딩을 실행할 수 없습니다.') as failure:
        service._ranked(WORLD, 2, '질문', service.episode_settings(WORLD, 2), [])
    assert failure.value.status == 503


def test_context_orders_settings_inside_the_budget_by_cosine_only_when_asked(monkeypatch, fake_encoder):
    from app.content_mcp import service as content_mcp

    encoder = fake_encoder(_cosine_vector)
    rows = [{'number': 1, 'versionId': 'v1', 'title': '1화', 'body': 'needle 하나.\n\nneedle 둘.'}]
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: rows if tool == 'work_manuscript_read' else [])
    world = _small_cosine_world()
    plain = context('small-work', 2, 'needle', 60_000, world=world, manuscripts='word')
    assert [item['ref'] for item in plain[0]] == ['card:a', 'card:b', 'card:c', 'relation:r'] and encoder.calls == []
    ranked = context('small-work', 2, 'needle', 60_000, world=world, manuscripts='word', rank_settings=True)
    assert [item['ref'] for item in ranked[0]] == ['card:c', 'card:b', 'relation:r', 'card:a']
    assert plain[1] and ranked[1] == plain[1] and ranked[2:] == plain[2:]  # 원고 발췌의 위치·순서와 gaps·info는 그대로다


def test_context_rank_settings_keeps_settings_without_a_document_last(fake_encoder):
    fake_encoder(_cosine_vector)
    world = _small_cosine_world(Card(id='blank', cardType='location', title='빈 카드', text=''))
    fitted = context('small-work', 2, 'needle', 60_000, world=world, manuscripts=None, rank_settings=True)
    assert [item['ref'] for item in fitted[0]] == ['card:c', 'card:b', 'relation:r', 'card:a', 'card:blank']


def test_context_rank_settings_embeds_each_document_once_across_questions_and_ranking_paths(fake_encoder):
    encoder = fake_encoder(_cosine_vector)
    world = _small_cosine_world()
    context('small-work', 2, 'needle', 60_000, world=world, manuscripts=None, rank_settings=True)
    context('small-work', 2, '다른 질문', 60_000, world=world, manuscripts=None, rank_settings=True)
    novelbrain._ranked(world, 2, '또 다른 질문', novelbrain.episode_settings(world, 2), [])  # 예산을 넘을 때의 경로도 같은 문서·캐시를 쓴다
    assert sum(text.startswith('passage:') for batch in encoder.calls for text in batch) == 4  # 카드 3 + 관계 1


def test_context_rank_settings_needs_no_model_when_there_are_no_settings(monkeypatch):
    from app.story_qa import service as story_qa

    monkeypatch.delenv('MANUSCRIPT_EMBEDDING_MODEL_DIR', raising=False)
    story_qa.get_encoder.cache_clear()
    assert context('empty-work', 2, '질문', 60_000, world=None, manuscripts=None, rank_settings=True) == ([], [], [], {'published': 0, 'world': False})
    blank = WorldSnapshot(worldId='blank', episode=2, cards=[Card(id='x', cardType='location', title='빈', text='')], relations=[])
    assert [item['ref'] for item in context('empty-work', 2, '질문', 60_000, world=blank, manuscripts=None, rank_settings=True)[0]] == ['card:x']


def test_context_adds_the_latest_episode_tail_when_search_misses_it(monkeypatch):
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval
    from app.retrieval.models import RetrievalResult

    monkeypatch.setattr(retrieval, 'retrieve', lambda scope, question: RetrievalResult(
        status='found', excerpts=[Excerpt(id='old', episode=1, quote='1화 문장')], gaps=[], steps=[],
        coverage={'expected': [{'number': n, 'versionId': 'v'} for n in (1, 2, 3)], 'withVerifiedExcerpt': [], 'withoutVerifiedExcerpt': []}))
    rows, reads = [{'number': n, 'versionId': 'v', 'title': f'{n}화', 'body': f'{n}화 끝 문장'} for n in (1, 2, 3)], []
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: reads.append(tool) or rows if tool == 'work_manuscript_read' else [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('w', 3, '이어서 써줘', 60_000, scope={'scopeToken': 'tok'}, tail=True)
    assert fitted is not None
    texts = [item['text'] for item in fitted[1]]
    assert '3화 끝 문장' in texts and '1화 문장' in texts and reads == ['work_manuscript_read']
    plain = context('w', 3, '이어서 써줘', 60_000, scope={'scopeToken': 'tok'})
    assert plain is not None and [item['text'] for item in plain[1]] == ['1화 문장'] and reads == ['work_manuscript_read']


def test_context_without_a_scope_token_searches_no_manuscript(monkeypatch):
    # Content는 발행 회차가 없을 때만 범위 토큰을 주지 않는다(#729). Q&A·집필은 Elasticsearch만 쓰므로 낱말 검색으로 대신하지 않는다.
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval

    called, reads = [], []
    rows = [{'number': 3, 'versionId': 'v', 'title': '3화', 'body': '카엘은 왔다.\n\n리라는 떠났다.'}]
    monkeypatch.setattr(retrieval, 'retrieve', lambda *args, **kwargs: called.append(1))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: reads.append(tool) or rows if tool == 'work_manuscript_read' else [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('w', 3, '카엘', 60_000)
    assert called == [] and reads == [] and fitted is not None and fitted[1] == [] and fitted[3]['published'] == 0
    with_tail = context('w', 3, '카엘', 60_000, tail=True)  # 토큰이 없으면 기준 회차 이하 발행 원고가 없어 집필도 읽을 끝이 없다
    assert with_tail is not None and with_tail[1] == [] and reads == []


def test_context_word_mode_ignores_the_scope_token(monkeypatch):
    # 원고 검수: 질의어가 초안 전체라 Elasticsearch(질문 앞 500자) 대신 낱말 검색만 쓴다.
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval

    called = []
    rows = [{'number': 2, 'versionId': 'v', 'title': '2화', 'body': '카엘은 왔다.'},
            {'number': 3, 'versionId': 'v', 'title': '3화', 'body': '바람만 분다.'}]
    monkeypatch.setattr(retrieval, 'retrieve', lambda *args, **kwargs: called.append(1))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: rows if tool == 'work_manuscript_read' else [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('word-work', 3, '카엘', 60_000, scope={'scopeToken': 'tok'}, manuscripts='word')
    assert called == [] and fitted is not None and fitted[3]['published'] == 2
    assert [item['text'] for item in fitted[1]] == ['카엘은 왔다.']  # anchor(3화 끝)는 붙이지 않는다


def test_context_without_manuscripts_reads_and_searches_no_manuscript(monkeypatch):
    # 세계관 검토: 원고 발췌를 쓰지 않으므로 받지도 않는다(버려질 원고가 카드 예산을 차지하지 않게).
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval

    called, reads = [], []
    monkeypatch.setattr(retrieval, 'retrieve', lambda *args, **kwargs: called.append(1))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: reads.append(tool) or [])
    fitted = context('w', 2, '카엘', 60_000, world=WORLD, scope={'scopeToken': 'tok'}, manuscripts=None)
    assert called == [] and reads == [] and fitted is not None and fitted[1] == [] and fitted[0]


def test_context_falls_back_to_word_search_when_retrieval_is_unavailable(monkeypatch):
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval
    from app.retrieval.errors import RetrievalUnavailable

    reads = []
    rows = [{'number': 3, 'versionId': 'v', 'title': '3화', 'body': '카엘은 왔다.'}]
    monkeypatch.setattr(retrieval, 'retrieve', lambda scope, question: (_ for _ in ()).throw(RetrievalUnavailable(503, '검색을 쓸 수 없어요')))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: reads.append(tool) or rows if tool == 'work_manuscript_read' else [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('w', 3, '카엘', 60_000, scope={'scopeToken': 'tok'})
    assert reads == ['work_manuscript_read'] and fitted is not None
    assert any('카엘은 왔다' in item['text'] for item in fitted[1])
    assert fitted[2] == ['원고 의미 검색을 쓸 수 없어 낱말 검색으로 찾았어요.']


def test_context_fallback_keeps_the_tail_only_for_writing(monkeypatch):
    # 503 낱말 대체(#1072): 질의 낱말은 2화에만 있다. 직전 회차 끝(manuscript:3:tail)은 집필(tail)만 받는다.
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval
    from app.retrieval.errors import RetrievalUnavailable

    rows = [{'number': 2, 'versionId': 'v2', 'title': '2화', 'body': '카엘은 왔다.'},
            {'number': 3, 'versionId': 'v3', 'title': '3화', 'body': '바람만 분다.'}]
    monkeypatch.setattr(retrieval, 'retrieve', lambda scope, question: (_ for _ in ()).throw(RetrievalUnavailable(503, '검색을 쓸 수 없어요')))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: rows if tool == 'work_manuscript_read' else [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    quiet = context('fallback-tail', 3, '카엘', 60_000, scope={'scopeToken': 'tok'})
    writing = context('fallback-tail', 3, '카엘', 60_000, scope={'scopeToken': 'tok'}, tail=True)
    assert quiet is not None and writing is not None
    assert 'manuscript:3:tail' not in [item['ref'] for item in quiet[1]]
    assert 'manuscript:3:tail' in [item['ref'] for item in writing[1]]


def test_context_propagates_retrieval_failures_other_than_unavailable(monkeypatch):
    from app.content_mcp import service as content_mcp
    from app.retrieval import service as retrieval
    from app.retrieval.errors import RetrievalFailure

    reads = []
    monkeypatch.setattr(retrieval, 'retrieve', lambda scope, question: (_ for _ in ()).throw(RetrievalFailure(502, '실패')))
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: reads.append(tool) or [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    with pytest.raises(RetrievalFailure):
        context('w', 3, '카엘', 60_000, scope={'scopeToken': 'tok'})
    assert reads == []


def test_context_keeps_the_latest_published_tail_when_the_query_matches_nothing(monkeypatch):
    from app.content_mcp import service as content_mcp

    body = '카엘은 왔다.\n\n리라는 떠났다.'
    rows = [{'number': 2, 'versionId': 'v2', 'title': '2화', 'body': '2화만의 문장'},
            {'number': 3, 'versionId': 'v3', 'title': '3화', 'body': body},
            {'number': 9, 'versionId': 'v9', 'title': '9화', 'body': '나중 회차 문장'}]
    monkeypatch.setattr(content_mcp, 'call', lambda tool, args: rows if tool == 'work_manuscript_read' else [])
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('tail-work', 3, '이어서 써줘', 60_000, manuscripts='word', tail=True)  # 집필의 503 낱말 검색 대체
    assert fitted is not None
    excerpts = fitted[1]
    assert any(item['episode'] == 3 and item['text'] == body for item in excerpts)
    assert all(item['episode'] == 3 and '나중 회차' not in item['text'] and '2화만' not in item['text'] for item in excerpts)


def test_context_reads_published_episodes_only_and_auth_failure_propagates(monkeypatch):
    from app.content_mcp import service as content_mcp
    from app.content_mcp.errors import ContentMcpFailure

    calls = []

    def call(tool, args):
        calls.append((tool, args))
        if tool == 'work_manuscript_read':
            return [{'number': 2, 'versionId': 'v2', 'title': '2화', 'body': '발행된 문장. ' + ('가' * 700)},
                    {'number': 8, 'versionId': 'v8', 'title': '8화', 'body': '나중 회차 문장'}]
        raise AssertionError(tool)

    monkeypatch.setattr(content_mcp, 'call', call)
    monkeypatch.setattr(content_mcp, 'linked_world', lambda work_id, episode: None)
    fitted = context('auth-work', 3, '발행된', 60_000, manuscripts='word')
    assert fitted is not None and calls == [('work_manuscript_read', {'id': 'auth-work', 'episode': 3})]
    assert all('발행된 문장' in item['text'] and '나중 회차' not in item['text'] for item in fitted[1])
    assert all('초안만 있는 문장' not in item['text'] for item in fitted[1])

    def denied(tool, args):
        raise ContentMcpFailure(404, '작품을 찾을 수 없어요.')

    monkeypatch.setattr(content_mcp, 'call', denied)
    with pytest.raises(ContentMcpFailure) as error:
        context('auth-work', 3, '발행된', 60_000, manuscripts='word')
    assert error.value.status == 404

