"""NovelBrain 계약 모델: 세계관 스냅샷·recall 결과·원고 발췌 입력.

StoryFork 전용 길이 제한은 두지 않는다. recall은 속성만 읽으므로 StoryFork `story_qa.models.Excerpt`도 넘길 수 있다.
"""

from typing import Literal

from pydantic import BaseModel


class Card(BaseModel):
    """세계관 카드. `text`는 카드 본문이고 인물 카드에서는 IDENTITY.md다. soul·goal·episodes는 인물 카드에만 있다."""
    id: str
    cardType: str
    title: str
    text: str
    soul: str = ''
    goal: str = ''
    episodes: dict[int, str] = {}
    revealFromEpisode: int | None = None


class Relation(BaseModel):
    """기준 회차 시점의 관계 하나. 끝점은 카드 id다. `denied`는 '그런 관계가 아님'을 작가가 적은 부정 관계다."""
    id: str
    source: str
    target: str
    label: str
    category: Literal['structural', 'emotional', 'identity'] | None = None
    direction: Literal['directed', 'symmetric'] | None = None
    polarity: Literal['asserted', 'denied'] = 'asserted'
    body: str = ''


class WorldSnapshot(BaseModel):
    """한 세계관의 카드와 `episode`화 시점의 관계 목록."""
    worldId: str
    episode: int
    cards: list[Card]
    relations: list[Relation]


class RecallItem(BaseModel):
    """찾은 근거 하나. ref 형식은 core 모듈 설명을 본다. source는 처음 찾은 방식이다."""
    ref: str
    source: Literal['graph', 'manuscript', 'bm25']
    text: str
    rank: int
    score: float


class Gap(BaseModel):
    """인물이 아는지 확인할 수 없어 결과에서 뺀 항목. 사실로 채우지 않는다."""
    ref: str
    reason: str


class RecallResult(BaseModel):
    items: list[RecallItem]
    gaps: list[Gap]
    stage: Literal[0, 1, 2, 3]


class Excerpt(BaseModel):
    """원고·설정·관계 발췌 입력. 필드만 맞으면 다른 Excerpt 구현도 쓸 수 있다."""
    id: str
    episode: int
    quote: str
    kind: Literal['manuscript', 'setting', 'relationship'] = 'manuscript'
    title: str = ''
