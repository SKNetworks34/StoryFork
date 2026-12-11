"""StoryFork Kotlin fixture와 novelbrain 복사본이 같은 내용인지 고정한다."""
from pathlib import Path

HERE = Path(__file__).resolve().parent
CONTENT = HERE / '../../../content-service/src/test/resources/initial-build'
LIB = HERE / '../../novelbrain/tests/extraction/fixtures'


def test_ai_result_known_fixture_matches_content_service_copy():
    name = 'ai-result-known.json'
    assert (CONTENT / name).read_bytes() == (LIB / name).read_bytes()
