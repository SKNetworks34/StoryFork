"""발행 회차 업데이트 병합. 정본 규칙은 Content ManuscriptBuildMapper·ManuscriptStructureVerifier다."""
from __future__ import annotations

import re
from collections import Counter

from pydantic import BaseModel, ConfigDict, Field

from novelbrain.extraction.models import Card, CharacterDocs, LoadPayload, Relation
from novelbrain.extraction.service import _base

_KNOWN_REF = re.compile(r'^0:k([0-9]+)$')
_KNOWN_BASES = frozenset({'explicit_alias', 'explicit_coreference', 'uncertain', 'distinct'})


class Model(BaseModel):
    model_config = ConfigDict(extra='forbid')


class ExistingCard(Model):
    id: str
    cardType: str
    title: str
    aliases: list[str] = Field(default_factory=list)
    episodes: dict[str, str] = Field(default_factory=dict)
    active: bool = True


class KnownMatch(Model):
    index: int | None


class MergeResult(Model):
    matched: dict[str, str]
    needs_review: set[str]
    memories: dict[str, dict[str, str]]
    new_cards: list[Card]
    relations: list[Relation]


def _both(quote: str, a: str, b: str) -> bool:
    long, short = (a, b) if len(a) >= len(b) else (b, a)
    return long in quote and (quote.replace(long, '') if long.find(short) >= 0 else quote).find(short) >= 0


def _as_str(row: dict, key: str) -> str:
    value = row.get(key)
    return '' if value is None else str(value)


def _as_int(row: dict, key: str) -> int:
    value = row.get(key)
    return 0 if value is None else int(value)


def known_matches(episodes: list[dict], identity: dict, known: list[set[str]]) -> dict[str, KnownMatch]:
    """AI knownLinks를 요청 카드 key별 결정으로 검증한다. 구조 오류는 ValueError."""
    rows = dict(sorted(((int(ep['number']), ep) for ep in episodes), key=lambda item: item[0]))
    mapping = {str(k): str(v) for k, v in (identity.get('mapping') or {}).items()}
    mentions = {}
    for n, row in rows.items():
        for m in row.get('mentions') or []:
            mentions[f'{n}:{m["id"]}'] = m

    claims = []
    for link in identity.get('knownLinks') or []:
        left, right, basis = _as_str(link, 'left'), _as_str(link, 'right'), _as_str(link, 'basis')
        matched = _KNOWN_REF.fullmatch(left)
        index = int(matched.group(1)) - 1 if matched else None
        if not (index is not None and 0 <= index < len(known) and right in mentions
                and mentions[right].get('kind') == 'character' and basis in _KNOWN_BASES and right in mapping):
            raise ValueError('INVALID_KNOWN_LINK')
        n = _as_int(link, 'evidenceEpisode')
        quote = _as_str(link, 'quote')
        source = (rows.get(n) or {}).get('source')
        grounded = (
            source is not None and n == _as_int(link, 'confirmedAt') and n >= int(right.split(':', 1)[0])
            and quote and source.find(quote) >= 0 and source.find(quote, source.find(quote) + 1) < 0
            and any(_both(quote, mentions[right]['name'], name) for name in known[index])
        )
        claims.append((index, basis, right, grounded))

    groups = []
    for n, row in rows.items():
        for s in row.get('statements') or []:
            if s.get('kind') == 'event':
                groups.append([f'{n}:{ref}' for ref in s.get('subjects') or []])
        for r in row.get('relationships') or []:
            groups.append([f'{n}:{r["source"]}', f'{n}:{r["target"]}'])

    def together(key: str, index: int) -> bool:
        own = {ref for ref in mentions if mapping.get(ref) == key}
        def alike(ref: str) -> bool:
            m = mentions.get(ref)
            if not m or m.get('kind') != 'character':
                return False
            name = m['name']
            return any(it == name or _base(it) == _base(name) for it in known[index])
        return any(any(ref in own for ref in group) and any(ref not in own and ref in mentions and alike(ref) for ref in group)
                   for group in groups)

    by_key: dict[str, list] = {}
    for index, basis, right, grounded in claims:
        by_key.setdefault(mapping[right], []).append((index, basis, grounded))

    result = {}
    for key, listed in by_key.items():
        apart = {index for index, basis, grounded in listed if basis == 'distinct' and grounded}
        named = [(index, basis, grounded) for index, basis, grounded in listed if basis != 'distinct' and index not in apart]
        if not named:
            continue
        indexes = list(dict.fromkeys(index for index, _, _ in named))
        single = indexes[0] if len(indexes) == 1 else None
        ok = (single is not None
              and any(grounded and basis != 'uncertain' for index, basis, grounded in named if index == single)
              and not together(key, single))
        result[key] = KnownMatch(index=single if ok else None)
    return result


def _names(title: str, aliases: list[str]) -> set[str]:
    return {name for raw in [title, *aliases] if (name := raw.strip())}


def known_characters(existing: list[ExistingCard]) -> list[ExistingCard]:
    """활성 인물 카드를 id 순으로. Kotlin ManuscriptBuildMapper.knownCharacters와 같다."""
    return sorted((c for c in existing if c.active and c.cardType == 'character'), key=lambda c: c.id)


def _match(existing: list[ExistingCard], cards: list[Card], known: dict[str, KnownMatch]):
    active = [c for c in existing if c.active]
    characters = known_characters(existing)

    def candidates(card: Card, normalize) -> list[ExistingCard]:
        wanted = {normalize(n) for n in _names(card.title, card.aliases)}
        return [c for c in active if c.cardType == card.cardType
                and any(normalize(n) in wanted for n in _names(c.title, c.aliases))]

    requests = [c for c in cards if c.cardType != 'event']
    exact = {c.key: candidates(c, lambda name: name) for c in requests}
    found = {}
    for c in requests:
        hits = exact[c.key] or candidates(c, _base)
        if not hits:
            decision = known.get(c.key)
            if decision is not None and decision.index is not None:
                index = decision.index
                if index < 0 or index >= len(characters):
                    raise ValueError('INVALID_KNOWN_INDEX')
                hits = [characters[index]]
        found[c.key] = hits
    claimed = Counter(hits[0].id for hits in exact.values() if len(hits) == 1)
    seen = Counter(card.id for hits in found.values() for card in hits)
    unique = {}
    for key, hits in found.items():
        if len(hits) != 1:
            continue
        counts = seen if not exact[key] else claimed
        if counts[hits[0].id] == 1:
            unique[key] = hits[0]
    unsure = {key for key in known if found.get(key) == []}
    review = {key for key, hits in found.items() if key not in unique and hits} | unsure
    return unique, review


def _added_memories(old: ExistingCard, card: Card) -> dict[str, str] | None:
    docs = card.characterDocs
    if docs is None:
        return None
    moved: dict[str, list[str]] = {}
    for number, text in ((int(k), v) for k, v in docs.episodes.items()):
        moved.setdefault(str(card.firstEpisode if number == 0 else number), []).append(text)
    return {k: '\n'.join(parts) for k, parts in moved.items() if k not in old.episodes}


def _normalize_new(card: Card) -> Card:
    docs = card.characterDocs
    if docs is None:
        return card
    episodes = {str(int(k)): v for k, v in docs.episodes.items()}
    return card.model_copy(update={'characterDocs': CharacterDocs(soul=docs.soul, goal=docs.goal, episodes=episodes)})


def _clean_relations(relations: list[Relation]) -> list[Relation]:
    active: set[str] = set()
    kept = []
    for r in sorted(relations, key=lambda row: row.fromEpisode):
        key = f'relation:{len(r.fromKey)}:{r.fromKey}:{len(r.toKey)}:{r.toKey}:{r.label}'
        if (key in active) == bool(r.ended):
            active ^= {key}
            kept.append(r)
    return kept


def merge_update(existing: list[ExistingCard], payload: LoadPayload,
                 known: dict[str, KnownMatch] | None = None) -> MergeResult:
    """기존 세계관에 새 회차 추출 결과를 맞춘다. 저장하지 않는다."""
    known = known or {}
    matched_cards, review = _match(existing, payload.cards, known)
    matched = {key: card.id for key, card in matched_cards.items()}
    memories: dict[str, dict[str, str]] = {}
    new_cards: list[Card] = []
    for card in payload.cards:
        old = matched_cards.get(card.key)
        if old is not None:
            added = _added_memories(old, card)
            if added:
                memories[old.id] = added
            continue
        new_cards.append(_normalize_new(card))
    return MergeResult(matched=matched, needs_review=review, memories=memories,
                       new_cards=new_cards, relations=_clean_relations(payload.relations))
