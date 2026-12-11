package ai.storyfork.content.world.client

import ai.storyfork.content.interest.entity.ContentEventOutboxEntity
import ai.storyfork.content.interest.repository.ContentEventOutboxRepository
import ai.storyfork.content.world.client.dto.ContentEventRequest
import ai.storyfork.content.world.client.dto.ContentEventResponse
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

@Component
class LocalEventClient(private val outbox: ContentEventOutboxRepository) : EventClient {
    override fun save(request: ContentEventRequest): ContentEventResponse {
        request.idempotencyKey?.let { key ->
            outbox.findByIdempotencyKey(key)?.let { return ContentEventResponse(it.id, created = false) }
        }
        return try {
            val saved = outbox.save(
                ContentEventOutboxEntity(
                    id = UUID.randomUUID(),
                    type = request.type,
                    recipientId = request.recipientMemberId,
                    targetType = request.resourceType,
                    targetId = request.resourceId,
                    detailTitle = request.detailTitle,
                    detailEpisode = request.detailEpisode,
                    detailSubject = request.detailSubject,
                    detailReason = request.detailReason,
                    idempotencyKey = request.idempotencyKey,
                ),
            )
            ContentEventResponse(saved.id, created = true)
        } catch (error: DataIntegrityViolationException) {
            val key = request.idempotencyKey ?: throw error
            val existing = outbox.findByIdempotencyKey(key) ?: throw error
            ContentEventResponse(existing.id, created = false)
        }
    }
}
