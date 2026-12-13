package ai.storyfork.content.world.service

import ai.storyfork.content.world.service.dto.CardPayload
import ai.storyfork.content.world.service.dto.RelationshipPayload
import java.util.UUID

/** sample-worlds.json 한 줄. Content는 예약(worldId·workId·ownerId)만 쓰고 steps는 world-service 시더가 읽는다. */
internal data class SampleWorld(
    val slug: String,
    val workId: String,
    val ownerId: String,
    val worldId: UUID,
    val name: String,
    val description: String,
    val steps: List<SampleWorldStep>,
)

internal data class SampleWorldStep(
    val episode: Int?,
    val cards: List<CardPayload>,
    val relationships: List<RelationshipPayload>,
    val relationshipEpisodes: Map<UUID, Int> = emptyMap(),
)
