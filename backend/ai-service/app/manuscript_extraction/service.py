"""검증된 원고 추출 → 근거 있는 정체 통합 → 기존 Content 적재 DTO 구성.

결정적 로직은 `novelbrain.extraction.service`, LLM 호출은 `agent`다. 호출자·테스트의 import·monkeypatch 대상 이름을 다시 보낸다.
"""
from app.manuscript_extraction import agent  # noqa: F401 — monkeypatch 대상
from novelbrain.extraction.service import (  # noqa: F401 — 호출자·테스트 re-export
    LABELS, _base, _evidence, _fit, _first, _hash, _inputs, _key, _known, _known_links, _line,
    _organize, _quote_start, _require, _resolution, _source_hash, _validate, organize,
)
from novelbrain.extraction.models import EpisodeExtraction, EpisodeText, IdentityResolution


def extract(episode: EpisodeText, instructions: str | None = None, model: str | None = None) -> EpisodeExtraction:
    """한 회차를 실제 LLM으로 구조화하고 원문·ID·유형·시점을 다시 검증한다. instructions·model은 회귀 평가가 지정한 프롬프트 버전의 본문·모델이다."""
    from novelbrain.extraction import service as lib
    propose = (lambda ep: agent.extract(ep, instructions, model)) if instructions is not None else (lambda ep: agent.extract(ep))
    return lib.extract(episode, propose)


def resolve(extractions: dict[int, object], known: list[dict] | None = None) -> IdentityResolution:
    """같은 종류·같은 이름은 기본으로 병합하고, 모델이 알린 동명이인·별칭 링크를 근거가 맞는 것만 적용한다.

    업데이트 작업은 known(기존 세계관 인물의 이름·별칭)도 같은 호출에 실어 새 회차의 인물과 이은 링크를 받는다(#952). 없으면 호출 모양이 이전과 같다.
    """
    from novelbrain.extraction import service as lib

    def propose(rows, known_chars):
        return agent.resolve(rows, known_chars) if known_chars else agent.resolve(rows)

    return lib.resolve(extractions, propose, known)
