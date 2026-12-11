"""발행 회차 업데이트 병합: Kotlin ManuscriptBuildMapper·ManuscriptStructureVerifier와 같은 규칙."""
import json
from pathlib import Path

import pytest

from novelbrain.extraction.merge import (
    ExistingCard, KnownMatch, known_characters, known_matches, merge_update,
)
from novelbrain.extraction.models import Card, CharacterDocs, LoadPayload, Relation

FIXTURES = Path(__file__).parent / 'fixtures'


def existing(id='hero', title='길동', card_type='character', aliases=(), episodes=None, active=True):
    return ExistingCard(id=id, cardType=card_type, title=title, aliases=list(aliases),
                        episodes=dict(episodes or {}), active=active)


def hero(episodes, first=11, title='길동', aliases=(), key='hero'):
    return Card(key=key, cardType='character', title=title, aliases=list(aliases), body='새 본문',
                firstEpisode=first, characterDocs=CharacterDocs(soul='새 SOUL', goal='새 GOAL', episodes=episodes))


def character(key, title):
    return Card(key=key, cardType='character', title=title, aliases=[], body='본문', firstEpisode=12,
                characterDocs=CharacterDocs(soul='', goal='', episodes={'12': 'b'}))


def payload(cards, relations=()):
    return LoadPayload(cards=list(cards), relations=list(relations))


# ── knownMatches (ManuscriptStructureVerifierTest) ──

def update_episode(n, source, mentions, events=(), relations=(), facts=()):
    return {
        'number': n, 'source': source,
        'mentions': [{'id': i, 'name': name, 'kind': kind, 'quote': source} for i, name, kind in mentions],
        'statements': (
            [{'id': f's{i}', 'kind': 'event', 'subjects': subjects} for i, subjects in enumerate(events)]
            + [{'id': f'f{i}', 'kind': 'fact', 'subjects': subjects} for i, subjects in enumerate(facts)]
        ),
        'relationships': [{'id': f'r{i}', 'source': a, 'target': b} for i, (a, b) in enumerate(relations)],
    }


def known_link(left, right, quote, basis='explicit_alias', confirmed_at=2, evidence_episode=None):
    return {'left': left, 'right': right, 'basis': basis, 'confirmedAt': confirmed_at,
            'evidenceEpisode': confirmed_at if evidence_episode is None else evidence_episode, 'quote': quote}


def known_identity(mapping, *links):
    return {'mapping': mapping, 'knownLinks': list(links)}


KNOWN_NAMES = [frozenset({'치삼', '황 노인'}), frozenset({'영희'})]
LONG_NAME = '김치삼은 장터로 나갔다.'
ONE_MENTION = [('m1', '김치삼', 'character')]
TO_CARD_A = {'2:m1': 'card-a'}


def judge(episodes, identity, names=None):
    return known_matches(episodes, identity, names if names is not None else KNOWN_NAMES)


def test_the_known_links_the_ai_service_wrote_are_read_back_as_the_same_decisions():
    """Kotlin: the known links the AI service wrote are read back as the same decisions"""
    data = json.loads((FIXTURES / 'ai-result-known.json').read_text())
    episodes = data['extractions']
    names = [frozenset({k['name'], *k['aliases']}) for k in data['known']]
    mapping = data['identity']['mapping']
    assert known_matches(episodes, data['identity'], names) == {
        mapping['2:m1']: KnownMatch(index=0),
        mapping['2:m2']: KnownMatch(index=None),
    }


def test_a_link_whose_quote_holds_the_new_name_and_a_name_of_the_existing_character_matches_that_character():
    """Kotlin: a link whose quote holds the new name and a name of the existing character matches that character"""
    both = '김치삼, 곧 치삼은 장터로 나갔다.'
    assert judge([update_episode(2, both, ONE_MENTION)],
                 known_identity(TO_CARD_A, known_link('0:k1', '2:m1', both))) == {'card-a': KnownMatch(index=0)}
    alias = '황 노인, 곧 박서방은 문을 열었다.'
    assert judge([update_episode(2, alias, [('m1', '박서방', 'character')])],
                 known_identity(TO_CARD_A, known_link('0:k1', '2:m1', alias))) == {'card-a': KnownMatch(index=0)}


def test_a_same_person_link_whose_evidence_does_not_hold_is_not_matched_but_flagged_for_review():
    """Kotlin: a same-person link whose evidence does not hold is not matched but flagged for review"""
    cases = [
        (LONG_NAME, known_link('0:k1', '2:m1', '김치삼은 어디에도 없다.')),
        (LONG_NAME, known_link('0:k1', '2:m1', LONG_NAME)),
        (f'{LONG_NAME} {LONG_NAME}', known_link('0:k1', '2:m1', LONG_NAME)),
        ('치삼은 장터로 나갔다.', known_link('0:k1', '2:m1', '치삼은 장터로 나갔다.')),
        ('김치삼은 시장으로 나갔다.', known_link('0:k2', '2:m1', '김치삼은 시장으로 나갔다.')),
        (LONG_NAME, known_link('0:k1', '2:m1', LONG_NAME, confirmed_at=3, evidence_episode=2)),
        (LONG_NAME, known_link('0:k1', '2:m1', '')),
    ]
    for source, link in cases:
        assert judge([update_episode(2, source, ONE_MENTION)], known_identity(TO_CARD_A, link)) == {
            'card-a': KnownMatch(index=None)
        }, link
    earlier = [update_episode(1, '김치삼 이야기가 먼저 나왔다.', []),
               update_episode(2, LONG_NAME, ONE_MENTION)]
    assert judge(earlier, known_identity(TO_CARD_A, known_link(
        '0:k1', '2:m1', '김치삼 이야기가 먼저 나왔다.', confirmed_at=1))) == {'card-a': KnownMatch(index=None)}


def test_only_an_explicit_same_person_link_to_one_candidate_matches_and_every_doubt_is_flagged():
    """Kotlin: only an explicit same-person link to one candidate matches and every doubt is flagged"""
    source = '김치삼, 곧 치삼은 영희와 장터로 나갔다.'
    episodes = [update_episode(2, source, ONE_MENTION)]

    def verdict(*links):
        return judge(episodes, known_identity(TO_CARD_A, *links))

    assert verdict(known_link('0:k1', '2:m1', source), known_link('0:k2', '2:m1', source)) == {
        'card-a': KnownMatch(index=None)}
    assert verdict(known_link('0:k1', '2:m1', source, 'uncertain')) == {'card-a': KnownMatch(index=None)}
    assert verdict(known_link('0:k1', '2:m1', source), known_link('0:k2', '2:m1', source, 'uncertain')) == {
        'card-a': KnownMatch(index=None)}
    assert verdict(known_link('0:k1', '2:m1', source, 'distinct'), known_link('0:k2', '2:m1', source)) == {
        'card-a': KnownMatch(index=1)}
    assert verdict(known_link('0:k1', '2:m1', source), known_link('0:k2', '2:m1', source),
                   known_link('0:k1', '2:m1', '원문에 없는 인용', 'distinct')) == {'card-a': KnownMatch(index=None)}
    assert verdict(known_link('0:k1', '2:m1', source, 'distinct')) == {}
    assert verdict(known_link('0:k1', '2:m1', source), known_link('0:k1', '2:m1', source, 'distinct')) == {}


def test_a_new_character_in_the_same_event_or_relation_as_the_existing_character_is_another_person():
    """Kotlin: a new character in the same event or relation as the existing character is another person"""
    source = '김치삼은 치삼과 함께 장터로 나갔다.'
    mentions = [('m1', '김치삼', 'character'), ('m2', '치삼', 'character')]
    link = known_link('0:k1', '2:m1', source)

    def verdict(mapping, events=(), relations=(), named=None, facts=()):
        return judge([update_episode(2, source, named or mentions, events, relations, facts)],
                     known_identity(mapping, link))

    apart = {'2:m1': 'card-a', '2:m2': 'card-b'}
    assert verdict(apart, events=[['m1', 'm2']]) == {'card-a': KnownMatch(index=None)}
    assert verdict(apart, relations=[('m2', 'm1')]) == {'card-a': KnownMatch(index=None)}
    assert verdict({**apart, '2:m3': 'card-c'}, events=[['m1', 'm3']],
                   named=mentions + [('m3', '치삼이', 'character')]) == {'card-a': KnownMatch(index=None)}
    assert verdict(apart, events=[['m1'], ['m2']]) == {'card-a': KnownMatch(index=0)}
    assert verdict(apart, facts=[['m1', 'm2']]) == {'card-a': KnownMatch(index=0)}
    assert verdict({'2:m1': 'card-a', '2:m2': 'card-a'}, events=[['m1', 'm2']]) == {'card-a': KnownMatch(index=0)}
    assert verdict({**apart, '2:m3': 'card-c'}, events=[['m1', 'm3']],
                   named=mentions + [('m3', '영희', 'character')]) == {'card-a': KnownMatch(index=0)}


def test_a_link_that_is_not_about_an_existing_character_and_a_new_character_is_refused():
    """Kotlin: a link that is not about an existing character and a new character is refused"""
    episodes = [update_episode(2, LONG_NAME, [('m1', '김치삼', 'character'), ('m2', '장터', 'location')])]
    mapping = {'2:m1': 'card-a', '2:m2': 'card-b'}
    for link in [
        known_link('0:k9', '2:m1', LONG_NAME), known_link('0:k1', '2:m9', LONG_NAME),
        known_link('0:k1', '2:m2', LONG_NAME), known_link('0:k1', '2:m1', LONG_NAME, 'same_name'),
        known_link('1:m1', '2:m1', LONG_NAME),
    ]:
        with pytest.raises(ValueError):
            judge(episodes, known_identity(mapping, link))
    with pytest.raises(ValueError):
        judge(episodes, known_identity(mapping, known_link('0:k1', '2:m1', LONG_NAME)), names=[])
    assert judge(episodes, {'mapping': {}}) == {}


def test_a_link_with_missing_fields_is_refused_like_empty_string_and_zero():
    """Kotlin path().asString()/asInt() missing → ""/0, then require → refuse."""
    episodes = [update_episode(2, LONG_NAME, ONE_MENTION)]
    with pytest.raises(ValueError):
        judge(episodes, {'mapping': TO_CARD_A, 'knownLinks': [{}]})


# ── match / remember / relations (ManuscriptBuildMapperTest, update=true · 재발행 제외) ──

def test_an_existing_card_of_the_same_type_and_name_only_gains_the_episode_memories_it_lacks():
    """Kotlin: an existing card of the same type and name only gains the episode memories it lacks"""
    old = existing('hero', '길동', aliases=['홍길동'], episodes={'0': '시작 전', '1': '산채', '12': '원본 12화'})
    result = merge_update([old], payload([hero({'00': '11화 기억', '12': '새 12화', '13': '13화 기억'})]))
    assert result.matched == {'hero': 'hero'}
    assert result.needs_review == set()
    assert result.new_cards == []
    assert result.memories['hero'] == {'11': '11화 기억', '13': '13화 기억'}
    assert '12' not in result.memories['hero']


def test_an_alias_that_equals_an_existing_name_matches_too_and_the_00_memory_goes_to_the_first_appearance():
    """Kotlin: an alias that equals an existing name matches too and the 00 memory goes to the first appearance"""
    old = existing('hero', '김철수', episodes={'1': '첫 만남'})
    result = merge_update([old], payload([hero({'00': '비밀'}, first=13, title='철수', aliases=['김철수'])]))
    assert result.matched == {'hero': 'hero'}
    assert result.memories['hero'] == {'13': '비밀'}


def test_a_card_with_no_match_is_added_as_a_new_private_card_and_another_type_or_a_removed_card_is_no_match():
    """Kotlin: a card with no match is added as a new private card and another type or a removed card is no match"""
    others = [
        existing('loc', '길동', card_type='location'),
        existing('gone', '길동', active=False),
        existing('other', '의적', episodes={'1': 'a'}),
    ]
    result = merge_update(others, payload([hero({'00': '시작 전', '11': '11화'})]))
    assert result.matched == {}
    assert result.needs_review == set()
    assert [c.key for c in result.new_cards] == ['hero']
    assert result.new_cards[0].characterDocs.episodes == {'0': '시작 전', '11': '11화'}


def test_two_matching_cards_make_a_new_card_that_is_flagged_for_review():
    """Kotlin: two matching cards make a new card that is flagged for review"""
    twins = [existing('a', '길동', episodes={'1': 'a'}),
             existing('b', '홍길동', aliases=['길동'], episodes={'1': 'b'})]
    result = merge_update(twins, payload([hero({'11': '11화'})]))
    assert result.matched == {}
    assert result.needs_review == {'hero'}
    assert [c.key for c in result.new_cards] == ['hero']


def test_two_new_cards_that_match_the_same_existing_card_are_both_added_as_flagged_new_cards():
    """Kotlin: two new cards that match the same existing card are both added as flagged new cards"""
    old = existing('hero', '길동', episodes={'1': 'a'})
    other = Card(key='other', cardType='character', title='의적', aliases=['길동'], body='본문',
                 firstEpisode=12, characterDocs=CharacterDocs(soul='', goal='', episodes={'12': 'b'}))
    result = merge_update([old], payload([hero({'11': 'a'}), other]))
    assert result.matched == {}
    assert result.needs_review == {'hero', 'other'}
    assert {c.key for c in result.new_cards} == {'hero', 'other'}


def test_a_name_variant_of_an_existing_card_matches_it_instead_of_adding_a_new_card():
    """Kotlin: a name variant of an existing card matches it instead of adding a new card"""
    for old_name, seen in [('치삼', '치삼이'), ('치삼이', '치삼'), ('영희', '영희는')]:
        old = existing('hero', old_name, episodes={'1': '첫 만남'})
        result = merge_update([old], payload([hero({'12': '12화'}, title=seen)]))
        assert result.matched == {'hero': 'hero'}, f'{old_name} ← {seen}'
        assert result.memories['hero'] == {'12': '12화'}
        assert result.new_cards == []


def test_a_name_that_only_looks_like_a_variant_stays_a_new_card():
    """Kotlin: a name that only looks like a variant stays a new card"""
    for old_name, seen in [('영희', '영희이'), ('순', '순이'), ('치삼', '치삼과')]:
        old = existing('hero', old_name, episodes={'1': '첫 만남'})
        result = merge_update([old], payload([hero({'12': '12화'}, title=seen)]))
        assert result.matched == {}
        assert result.needs_review == set()
        assert [c.key for c in result.new_cards] == ['hero']


def test_an_exact_name_is_matched_before_a_variant_and_two_variant_candidates_are_not_merged():
    """Kotlin: an exact name is matched before a variant and two variant candidates are not merged"""
    plain = existing('hero', '치삼', episodes={'1': 'a'})
    suffixed = existing('sfx', '치삼이', episodes={'1': 'b'})
    for seen, expect in [('치삼', 'hero'), ('치삼이', 'sfx')]:
        result = merge_update([plain, suffixed], payload([hero({'12': '12화'}, title=seen)]))
        assert result.matched == {'hero': expect}
    twins = [existing('a', '치삼이', episodes={'1': 'a'}), existing('b', '치삼아', episodes={'1': 'b'})]
    result = merge_update(twins, payload([hero({'12': '12화'}, title='치삼')]))
    assert result.matched == {}
    assert result.needs_review == {'hero'}


def test_a_variant_never_takes_a_card_that_another_new_card_names_exactly_and_two_new_variants_do_not_merge():
    """Kotlin: a variant never takes a card that another new card names exactly and two new variants do not merge"""
    old = existing('hero', '치삼', episodes={'1': 'a'})
    pair = merge_update([old], payload([character('exact', '치삼'), character('variant', '치삼이')]))
    assert pair.matched == {'exact': 'hero'}
    assert pair.needs_review == {'variant'}
    twins = merge_update([old], payload([character('a', '치삼이'), character('b', '치삼아')]))
    assert twins.matched == {}
    assert twins.needs_review == {'a', 'b'}


def test_a_name_variant_also_matches_a_card_that_is_not_a_character():
    """Kotlin: a name variant also matches a card that is not a character"""
    group = existing('g', '활빈당', card_type='organization')
    variant = Card(key='group', cardType='organization', title='활빈당은', aliases=[], body='새 본문', firstEpisode=11)
    result = merge_update([group], payload([variant]))
    assert result.matched == {'group': 'g'}
    assert result.new_cards == []
    assert result.memories == {}


def test_a_title_or_an_alias_on_either_side_takes_part_in_the_variant_match():
    """Kotlin: a title or an alias on either side takes part in the variant match"""
    old = existing('hero', '의적', aliases=['치삼'], episodes={'1': 'a'})
    assert merge_update([old], payload([hero({'12': '12화'}, title='치삼이')])).matched == {'hero': 'hero'}
    assert merge_update([old], payload([hero({'12': '12화'}, aliases=['치삼아'])])).matched == {'hero': 'hero'}


def test_the_known_characters_are_the_active_characters_of_the_basis_in_card_id_order():
    """Kotlin: the known characters are the active characters of the basis in card id order"""
    high = existing('00000000-0000-0000-0000-00000000000b', '치삼')
    low = existing('00000000-0000-0000-0000-00000000000a', '영희')
    cards = [high, existing('loc', '장터', card_type='location'), existing('gone', '옛 인물', active=False), low]
    assert [c.id for c in known_characters(cards)] == [low.id, high.id]


def test_an_ai_match_puts_a_character_no_letters_matched_onto_the_existing_card_and_adds_only_memories():
    """Kotlin: an AI match puts a character no letters matched onto the existing card and adds only memories"""
    old = existing('hero', '치삼', episodes={'1': '첫 만남'})
    index = known_characters([old]).index(old)
    result = merge_update([old], payload([hero({'12': '12화'}, title='김치삼')]),
                          known={'hero': KnownMatch(index=index)})
    assert result.matched == {'hero': 'hero'}
    assert result.memories['hero'] == {'12': '12화'}


def test_letters_come_first_and_the_ai_decision_is_read_only_for_a_request_no_letters_matched():
    """Kotlin: letters come first and the AI decision is read only for a request no letters matched"""
    a = existing('hero', '치삼', episodes={'1': 'a'})
    b = existing('other', '영희', episodes={'1': 'b'})
    other = {'hero': KnownMatch(index=known_characters([a, b]).index(b))}
    for title in ('치삼', '치삼이'):
        result = merge_update([a, b], payload([hero({'12': '12화'}, title=title)]), known=other)
        assert result.matched == {'hero': 'hero'}, title


def test_an_out_of_range_or_negative_ai_index_is_refused():
    """Kotlin characters[index] refuses negative or out-of-range index."""
    old = existing('hero', '치삼', episodes={'1': 'a'})
    for index in (-1, 1, 99):
        with pytest.raises(ValueError):
            merge_update([old], payload([hero({'12': '12화'}, title='김치삼')]),
                         known={'hero': KnownMatch(index=index)})


def test_an_ai_decision_that_is_not_sure_makes_a_new_card_flagged_for_review_and_no_ai_link_leaves_it_unflagged():
    """Kotlin: an AI decision that is not sure makes a new card flagged for review and no AI link leaves it unflagged"""
    basis = [existing('hero', '치삼', episodes={'1': 'a'})]
    unsure = merge_update(basis, payload([hero({'12': '12화'}, title='김치삼')]), known={'hero': KnownMatch(index=None)})
    assert unsure.matched == {}
    assert unsure.needs_review == {'hero'}
    plain = merge_update(basis, payload([hero({'12': '12화'}, title='김치삼')]), known={})
    assert plain.matched == {}
    assert plain.needs_review == set()


def test_an_ai_match_gives_way_to_a_request_that_names_the_same_card_and_two_ai_matches_to_one_card_do_not_merge():
    """Kotlin: an AI match gives way to a request that names the same card and two AI matches to one card do not merge"""
    basis = [existing('hero', '치삼', episodes={'1': 'a'})]
    index = 0
    named = merge_update(basis, payload([character('exact', '치삼'), character('ai', '김치삼')]),
                         known={'ai': KnownMatch(index=index)})
    assert named.matched == {'exact': 'hero'}
    assert named.needs_review == {'ai'}
    two = merge_update(basis, payload([character('a', '김치삼'), character('b', '박치삼')]),
                       known={'a': KnownMatch(index=index), 'b': KnownMatch(index=index)})
    assert two.matched == {}
    assert two.needs_review == {'a', 'b'}


def test_an_event_card_is_always_new():
    """Kotlin: an event card is always new"""
    old = existing('ev', '11화 · 사건', card_type='event')
    event = Card(key='event', cardType='event', title='11화 · 사건', aliases=[], body='발생: 11화', firstEpisode=11)
    result = merge_update([old], payload([event]))
    assert result.matched == {}
    assert result.needs_review == set()
    assert [c.key for c in result.new_cards] == ['event']


def test_a_matched_card_that_gains_nothing_is_left_out_and_one_without_docs_gets_only_the_new_memories():
    """Kotlin: a matched card that gains nothing is left out and one without docs gets only the new memories"""
    place = existing('g', '활빈당', card_type='organization')
    group = Card(key='group', cardType='organization', title='활빈당', aliases=[], body='새 본문', firstEpisode=11)
    bare = existing('hero', '길동')
    result = merge_update([place, bare], payload([group, hero({'11': '11화'})]))
    assert result.matched == {'group': 'g', 'hero': 'hero'}
    assert 'g' not in result.memories
    assert result.memories['hero'] == {'11': '11화'}
    assert result.new_cards == []
    untouched = merge_update([place], payload([group]))
    assert untouched.matched == {'group': 'g'}
    assert untouched.memories == {}
    assert untouched.new_cards == []


def test_a_restated_start_and_an_end_without_its_start_are_left_out_instead_of_failing_the_whole_load():
    """Kotlin: a restated start and an end without its start are left out instead of failing the whole load"""
    relations = [
        Relation(fromKey='hero', toKey='group', label='소속', fromEpisode=1, ended=False),
        Relation(fromKey='hero', toKey='group', label='소속', fromEpisode=2, ended=False),
        Relation(fromKey='group', toKey='hero', label='동맹', fromEpisode=3, ended=True),
        Relation(fromKey='hero', toKey='group', label='소속', fromEpisode=4, ended=True),
        Relation(fromKey='hero', toKey='group', label='소속', fromEpisode=5, ended=True),
    ]
    cards = [
        Card(key='hero', cardType='character', title='길동', aliases=[], body='b', firstEpisode=1),
        Card(key='group', cardType='organization', title='활빈당', aliases=[], body='b', firstEpisode=1),
    ]
    result = merge_update([], payload(cards, relations))
    kept = [(r.fromEpisode, r.ended) for r in result.relations]
    assert kept == [(1, False), (4, True)]


def test_relations_use_the_matched_card_id_and_are_added_at_their_own_episode_without_touching_existing_ones():
    """Kotlin: relations use the matched card id and are added at their own episode without touching existing ones"""
    old = existing('hero', '길동', episodes={'1': '산채'})
    group = Card(key='group', cardType='organization', title='활빈당', aliases=[], body='활빈당', firstEpisode=12)
    result = merge_update([old], payload([hero({'12': '12화'}), group],
                                        [Relation(fromKey='hero', toKey='group', label='소속', fromEpisode=12, ended=False)]))
    assert result.matched == {'hero': 'hero'}
    assert [c.key for c in result.new_cards] == ['group']
    assert len(result.relations) == 1
    assert result.relations[0].fromKey == 'hero' and result.relations[0].toKey == 'group'
