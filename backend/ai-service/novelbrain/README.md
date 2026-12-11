# novelbrain

세계관 카드·관계 스냅샷에서 인물 시점 기억을 찾는 순수 함수 라이브러리다. Content MCP·검색·추적·모델 로드는 없다.

## 설치

StoryFork ai-service는 경로 의존성으로 쓴다. 다른 프로젝트(예: StoryFork Lite)는 태그 git 의존성:

```text
novelbrain @ git+https://github.com/SKNetworks34/StoryFork@novelbrain-v0.1.0#subdirectory=backend/ai-service/novelbrain
```

E5 ONNX 로더를 쓰려면 optional extra:

```text
uv add 'novelbrain[e5] @ git+https://github.com/SKNetworks34/StoryFork@novelbrain-v0.1.0#subdirectory=backend/ai-service/novelbrain'
# 또는: pip install 'novelbrain[e5] @ git+https://github.com/SKNetworks34/StoryFork@novelbrain-v0.1.0#subdirectory=backend/ai-service/novelbrain'
```

## 공개 API

`novelbrain.__all__` 참고.

`recall(..., encoder=...)`는 추적 없는 한 번 조회다. 인물 3단계(와 내부 코사인 경로)는 `encoder`가 필요하다.

작가용 검색의 순수 부분:

```python
from novelbrain import word_passages, select_context

passages, published, anchor = word_passages(work_id, rows, episode, query, tail=True)
settings, excerpts, gaps, info = select_context(
    world, episode, query, budget, passages, anchor, encoder=encoder, published=published)
```

## E5 encoder 주입

라이브러리는 E5를 로드하지 않는다(optional `E5Encoder`는 디렉터리만 연다). `encoder`는 아래 모양이면 된다.

- `encoder.encode(list[str]) -> list[list[float]]`
- `encoder.tokenizer.encode(str).offsets` (토큰 오프셋 시퀀스)

코사인이 필요한데 `encoder`가 `None`이면 BM25로 대체하지 않고 `ValueError`를 낸다.
