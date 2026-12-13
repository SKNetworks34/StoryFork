package ai.storyfork.content.world.service.dto

import com.fasterxml.jackson.annotation.JsonInclude
import java.util.UUID

data class WorldDraftResponse(
    val worldId: UUID, val draftRevision: Long, val currentRevisionId: UUID?, val baseWorldRevisionId: UUID?,
    val name: String, val description: String, val cards: List<CardPayload>, val relationships: List<RelationshipPayload>,
    val relationshipVersion: Long = 0, val relationshipStatus: String = "current",
    val visibility: String = "private", val genre: String? = null, val hasCover: Boolean = false,
    /** 이 세계관에 연결된 소설(1:1, DEC-46). 소유자 HTTP 응답에서만 채우고 연결이 없으면 null이다. */
    val linkedWorkId: String? = null,
    /** 관계 id → 그 시점 관계가 시작된 회차(가장 최근 연결의 'N화부터', DEC-54 2단계). [relationships]와 같은 시점이다. */
    val relationshipEpisodes: Map<UUID, Int> = emptyMap(),
    /** summary 초안만 그 시점 활성 관계 수다. 기본 응답과 미완료는 null(#1038). */
    val relationshipCount: Int? = null,
    /** summary 초안만 그 시점 활성 관계의 카드별 끝점 등장 수다. 0인 카드는 없고, 기본 응답과 미완료는 null(#1038). */
    val relationshipDegrees: Map<UUID, Int>? = null,
    /** summary 초안만 true. 기본 응답은 null이라 빠진다(#1038). */
    @JsonInclude(JsonInclude.Include.NON_NULL) val cardsLite: Boolean? = null
)
