package ai.storyfork.content.world.client.dto

import java.util.UUID

/** Content V16이 남긴 샘플 세계관 예약(작품·세계관 id 짝). */
data class SampleWorldReservation(val worldId: UUID, val workId: String, val ownerId: String)
