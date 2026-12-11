package ai.storyfork.content.world.client

import ai.storyfork.content.interest.entity.ContentEventOutboxEntity
import ai.storyfork.content.interest.repository.ContentEventOutboxRepository
import org.springframework.stereotype.Component

@Component
class LocalEventClient(private val outbox: ContentEventOutboxRepository) : EventClient {
    override fun save(entity: ContentEventOutboxEntity): ContentEventOutboxEntity = outbox.save(entity)
}
