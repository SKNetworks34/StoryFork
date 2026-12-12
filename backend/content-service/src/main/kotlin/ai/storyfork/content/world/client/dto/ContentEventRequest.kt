package ai.storyfork.content.world.client.dto

import java.util.UUID

/** World → Content 알림 outbox 저장 요청. [idempotencyKey]가 같으면 기존 행을 돌려준다(D7). */
data class ContentEventRequest(
    val idempotencyKey: String?,
    val type: String,
    val recipientMemberId: String,
    val resourceType: String,
    val resourceId: String,
    val detailTitle: String? = null,
    val detailEpisode: Int? = null,
    val detailSubject: String? = null,
    val detailReason: String? = null,
)

data class ContentEventResponse(val id: UUID, val created: Boolean)
