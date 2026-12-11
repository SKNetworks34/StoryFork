package ai.storyfork.content.world.client

import ai.storyfork.content.interest.entity.ContentEventOutboxEntity
import ai.storyfork.content.interest.repository.ContentEventOutboxRepository
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class LocalEventClientTest {
    private val outbox = mock(ContentEventOutboxRepository::class.java)
    private val client = LocalEventClient(outbox)

    @Test fun `save delegates args and returns the same result`() {
        val entity = ContentEventOutboxEntity(UUID.randomUUID(), "content.operator.world-restricted", "owner", "world", "id")
        `when`(outbox.save(entity)).thenReturn(entity)
        assertSame(entity, client.save(entity))
        verify(outbox).save(entity)
    }
}
