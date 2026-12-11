package ai.storyfork.world.search

import java.util.UUID
import org.springframework.stereotype.Service

/**
 * 공개 세계관 검색 후보.
 * ponytail: world-service는 Elasticsearch를 두지 않는다. null이면 호출자가 DB 전체를 읽는다(Content에서 색인 끈 것과 같음).
 * 색인이 World로 오면 SearchElasticsearch를 붙인다.
 */
@Service
class SearchCandidates {
    fun worlds(term: String): Set<UUID>? = null
    fun cardWorlds(term: String): Set<UUID>? = null
}
