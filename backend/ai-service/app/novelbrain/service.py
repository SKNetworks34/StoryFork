"""NovelBrain StoryFork 어댑터: Content MCP·검색·추적·E5 공급. 순수 계산은 `novelbrain.core`.

호출자가 쓰던 라이브러리 이름은 여기서 다시 보낸다.
"""

import json
from collections.abc import Callable, Sequence
from typing import Literal

from app import tracing
from app.story_qa.models import Excerpt
from app.novelbrain.models import RecallItem, RecallResult, WorldSnapshot, world_snapshot
from novelbrain import core as _core
from novelbrain.core import (  # noqa: F401 — 호출자·테스트 re-export
    _MANUSCRIPTS, _RUN, _as_of, _bm25_build, _bm25_score, _covers, _documents, _fold, _graph,
    _latest_manuscript, _mention_pattern, _paragraphs,
    bm25_rank, episode_settings, filter_for_character, manuscript_passages, ppr, relation_text, rrf,
    seed_cards, tokenize,
)

CONTEXT_LIMIT = 60_000
SETTINGS_TRIMMED = '세계관이 커서 요청과 관련된 설정 {count}개만 참고했어요.'
SEARCH_FALLBACK = '원고 의미 검색을 쓸 수 없어 낱말 검색으로 찾았어요.'

_UNSET = object()


class _StoryEncoder:
    """get_encoder는 encode/tokenizer 사용 때 읽는다(빈 질의·빈 문서 단축·판정 ValueError 순서 유지)."""

    # ponytail: 0벡터면 라이브러리 `_cosines`가 ZeroDivisionError; 정규화 가드는 임베딩 품질 이슈가 날 때

    def __init__(self):
        self._inner = None

    def _load(self):
        from app.story_qa import service as story_qa
        from app.story_qa.errors import StoryQaFailure
        try:
            enc = story_qa.get_encoder()
        except ValueError:
            raise StoryQaFailure(422, '원고 임베딩 입력 한도 초과') from None
        except Exception:
            raise StoryQaFailure(503, '로컬 원고 임베딩을 실행할 수 없습니다.') from None
        if self._inner is not enc:
            self._inner = enc
            with _core._RECALL_LOCK:
                _core._EMBEDDINGS.clear()  # get_encoder가 바뀌면(테스트 monkeypatch) 옛 벡터를 쓰지 않는다
        return self._inner

    @property
    def tokenizer(self):
        tok = self._load().tokenizer

        class _Proxy:
            def encode(self, text, _tok=tok):
                from app.story_qa.errors import StoryQaFailure
                try:
                    return _tok.encode(text)
                except ValueError:
                    raise StoryQaFailure(422, '원고 임베딩 입력 한도 초과') from None
                except Exception:
                    raise StoryQaFailure(503, '로컬 원고 임베딩을 실행할 수 없습니다.') from None

        return _Proxy()

    def encode(self, texts):
        from app.story_qa.errors import StoryQaFailure
        try:
            return self._load().encode(texts)
        except ValueError:
            raise StoryQaFailure(422, '원고 임베딩 입력 한도 초과') from None
        except Exception:
            raise StoryQaFailure(503, '로컬 원고 임베딩을 실행할 수 없습니다.') from None


_STORY_ENCODER = _StoryEncoder()


def _ranked(snapshot: WorldSnapshot, episode: int, query: str, settings: list[dict], passages: list[dict]) -> list[dict]:
    return _core._ranked(snapshot, episode, query, settings, passages, encoder=_STORY_ENCODER)


def _recalled(world: WorldSnapshot, items: list[RecallItem]) -> dict:
    """추적용 회상 결과: 항목의 ref·점수와, 카드 항목(`card:<id>[#문서]`)은 카드 id·제목. 본문(text)은 담지 않는다."""
    titles = {c.id: c.title for c in world.cards}
    recalled = []
    for i in items:
        kind, _, rest = i.ref.partition(':')
        card_id = rest.partition('#')[0]
        recalled.append({'ref': i.ref, **({'card_id': card_id, 'title': titles.get(card_id)} if kind == 'card' else {}), 'score': i.score})
    return {'recalled': recalled, 'count': len(items)}


def _recall(world: WorldSnapshot, character_id: str | None, episode: int, query: str, stage: Literal[0, 1, 2, 3] = 3,
            manuscript: Sequence[Excerpt] = (), k: int = 8) -> RecallResult:
    """추적 없는 조회. 인물 3단계는 encoder 프록시를 넘긴다(실제 로드는 코사인 때)."""
    encoder = _STORY_ENCODER if stage == 3 and character_id is not None else None
    return _core.recall(world, character_id, episode, query, stage, manuscript, k, encoder=encoder)


def _word_manuscripts(content_mcp, work_id: str, episode: int, query: str, tail: bool):
    raw = content_mcp.call('work_manuscript_read', {'id': work_id, 'episode': episode})
    rows = [row for row in raw if isinstance(row, dict)] if isinstance(raw, list) else []
    published = sum(1 for row in rows if isinstance(row.get('number'), int) and not isinstance(row.get('number'), bool) and 1 <= row['number'] <= episode)
    passages = manuscript_passages(work_id, rows, episode, query)
    anchor = _latest_manuscript(rows, episode) if tail else None  # ponytail: 끝 1,000자. 질문이 안 맞아도 기준 회차의 발행 원고는 남긴다.
    if anchor is not None and not _covers(anchor, passages):
        passages = [anchor, *passages]
    return passages, published, anchor


def _search_manuscripts(scope: dict, query: str, episode: int):
    """범위 토큰의 Elasticsearch 발췌. Content 503이면 None. 다른 검색 오류는 그대로 올라간다."""
    from app.retrieval.errors import RetrievalUnavailable
    from app.retrieval.models import RetrievalScope
    from app.retrieval.service import retrieve

    try:
        result = retrieve(RetrievalScope.model_validate(scope), query)
    except RetrievalUnavailable:
        return None
    passages = [{'ref': item.id if item.id.startswith('manuscript:') else f'manuscript:{item.id}', 'type': 'manuscript',
                 'title': item.title, 'text': item.quote, 'episode': item.episode}
                for item in result.excerpts if item.kind == 'manuscript' and item.episode <= episode]
    numbers = {ref.number for ref in result.coverage.expected if 1 <= ref.number <= episode}
    latest = max((item['episode'] for item in passages), default=None)
    anchor = next((item for item in reversed(passages) if item['episode'] == latest), None)
    return passages, len(numbers or {item['episode'] for item in passages}), anchor, max(numbers, default=None)


def context(work_id: str, episode: int, query: str, budget: int, world: dict | WorldSnapshot | None = _UNSET,
            measure: Callable[[list[dict], list[dict]], str] | None = None, scope: dict | None = None, *,
            manuscripts: Literal['search', 'word'] | None = 'search', tail: bool = False, rank_settings: bool = False,
            ) -> tuple[list[dict], list[dict], list[str], dict] | None:
    """세계관 설정과 발행 원고 발췌를 한 예산(글자 수) 안에 고른다. `(설정, 발췌, gaps, {published, world})`.

    설정이 예산 안이면 그 회차 공개 설정을 전부 넣고 남은 자리에 원고를 검색 순서로 넣는다. 넘치면 recall 순위대로 섞어 넣는다.
    일부만 넣으면 gaps 한 줄. 설정을 비워도 예산을 넘으면 None이다. `world`를 넘기면 세계관은 다시 읽지 않는다.
    원고 후보(`manuscripts`, 업무 Agent별 결정 #1055):
    - `search`(Q&A·집필): `scope` 토큰의 Elasticsearch 발췌. Content가 검색을 쓸 수 없으면(503) 낱말 검색으로 돌아가고 gaps에 한 줄을 남긴다.
      토큰이 없으면 원고를 찾지 않는다: Content는 기준 회차 이하에 발행 판본이 없을 때만 토큰을 빼므로(#729) 읽을 원고도 없다.
    - `word`(원고 검수): 질의어가 초안 전체라 토큰과 관계없이 발행 원고 낱말 검색(BM25)만 쓴다.
    - `None`(세계관 검토): 원고를 읽지도 찾지도 않는다.
    `tail`(집필)이면 기준 회차까지 가장 최근 발행 회차의 끝 1,000자(anchor)를 질의와 관계없이 넣는다.
    `rank_settings`(Q&A)이면 설정이 예산 안이어도 질문과의 E5 코사인 순(DEC-63, 예산을 넘을 때의 설정 순서와 같다)으로 돌려준다.
    Q&A는 발췌 상한(16건) 때문에 순서가 선택을 정한다. 다른 업무는 예산 안이면 설정을 전부 넣어 순서가 선택을 바꾸지 않으므로 E5를 부르지 않는다.
    """
    from app.content_mcp import service as content_mcp

    if world is _UNSET:
        world = content_mcp.linked_world(work_id, episode)
    search_gap, passages, published, anchor = None, [], 0, None
    if manuscripts == 'word':
        passages, published, anchor = _word_manuscripts(content_mcp, work_id, episode, query, tail)
    elif manuscripts == 'search' and scope and scope.get('scopeToken'):
        found = _search_manuscripts(scope, query, episode)
        if found is None:
            passages, published, anchor = _word_manuscripts(content_mcp, work_id, episode, query, tail)
            search_gap = SEARCH_FALLBACK
        else:
            passages, published, anchor, newest = found
            if not tail:
                anchor = None
            elif newest is not None and (anchor is None or anchor['episode'] < newest):
                # ponytail: 검색이 직전 발행 회차를 놓친 이어쓰기만 원고를 한 번 더 읽어 끝 1,000자를 붙인다.
                raw = content_mcp.call('work_manuscript_read', {'id': work_id, 'episode': episode})
                latest = _latest_manuscript(raw if isinstance(raw, list) else [], episode)
                if latest is not None:
                    passages, anchor = [latest, *passages], latest
    try:
        snapshot = _as_of(world, episode) if isinstance(world, WorldSnapshot) else _as_of(world_snapshot(world, episode), episode) if isinstance(world, dict) else None
    except ValueError:
        raise
    settings = episode_settings(snapshot, episode) if snapshot is not None else []

    def size(chosen: list[dict], picked: list[dict]) -> int:
        if measure is not None:
            return len(measure(chosen, picked))
        return len(json.dumps({'settings': chosen, 'excerpts': picked}, ensure_ascii=False, separators=(',', ':')))

    if size(settings, []) <= budget:
        chosen = (_core._by_relevance(snapshot, query, settings, encoder=_STORY_ENCODER)
                  if rank_settings and settings else settings)
        picked, trimmed = [], False
        for item in passages:
            if size(chosen, picked + [item]) > budget:
                break
            picked.append(item)
    elif size([], []) > budget:
        return None
    else:
        chosen, picked = [], []
        for item in _ranked(snapshot, episode, query, settings, passages):
            nxt = (chosen + [item], picked) if not item['ref'].startswith('manuscript:') else (chosen, picked + [item])
            if size(*nxt) > budget:
                break
            chosen, picked = nxt
        trimmed = True
    if anchor is not None and not _covers(anchor, picked):
        trial, narrowed, before = [anchor, *picked], chosen, len(chosen)
        while len(trial) > 1 and size(narrowed, trial) > budget:
            trial.pop()
        while trial and size(narrowed, trial) > budget and narrowed:
            narrowed = narrowed[:-1]
        if trial and size(narrowed, trial) <= budget:
            chosen, picked = narrowed, trial
            trimmed = trimmed or len(chosen) < before
    gaps = [SETTINGS_TRIMMED.format(count=len(chosen))] if trimmed else (
        [SETTINGS_TRIMMED.format(count=len(chosen) + len(picked))] if passages and len(picked) < len(passages) else [])
    if search_gap:
        gaps = [search_gap, *gaps]
    return chosen, picked, gaps, {'published': published, 'world': snapshot is not None}


def recall(world: WorldSnapshot, character_id: str | None, episode: int, query: str, stage: Literal[0, 1, 2, 3] = 3,
           manuscript: Sequence[Excerpt] = (), k: int = 8) -> RecallResult:
    """`_recall`(단계·k 규칙은 라이브러리 `novelbrain.core.recall`)의 한 번의 조회를 `novelbrain.recall` 추적 span(retriever)으로 감싼다(DEC-58). 결과는 그대로다. 인물 3단계는 로컬 E5 모델을 부르므로 모델이 없거나 인코딩이 실패하면 `StoryQaFailure`가 그대로 올라온다(DEC-64).

    input은 인물(`character_id`, 나레이터는 None)·기준 회차·단계와 질문 앞 500자, output은 찾은 항목의 ref·점수와 카드 제목뿐이다.
    카드·관계·원고 본문은 설정 본문 참조 규칙에 따라 남기지 않는다. 실패하면 span이 ERROR로 남고 예외는 그대로 올라간다.
    ponytail: 요청 밖(평가 하네스 `eval/novelbrain`)에서 LANGFUSE 키가 있으면 호출마다 루트 trace가 생긴다. 하네스는 키 없이 돌린다.
    """
    with tracing.observe('novelbrain.recall', as_type='retriever',
                         input={'actor_id': character_id, 'episode': episode, 'stage': stage, 'query': query[:500]}) as span:
        result = _recall(world, character_id, episode, query, stage, manuscript, k)
        span.update(output=_recalled(world, result.items))
    return result
