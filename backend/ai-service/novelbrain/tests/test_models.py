import pytest
from pydantic import ValidationError

from novelbrain.models import Card, Gap, RecallItem, RecallResult, Relation


@pytest.mark.parametrize('build', [
    lambda: RecallItem(ref='card:c', source='web', text='t', rank=1, score=0.1),
    lambda: Relation(id='r', source='a', target='b', label='x', polarity='both'),
    lambda: RecallResult(items=[], gaps=[], stage=4),
    lambda: RecallResult(items=[], gaps=[], stage=-1),
])
def test_recall_models_only_accept_the_contract_vocabulary(build):
    with pytest.raises(ValidationError):
        build()
