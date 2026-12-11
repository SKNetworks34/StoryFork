package ai.storyfork.content.world.client

import ai.storyfork.content.interest.entity.ContentEventOutboxEntity
import ai.storyfork.content.interest.repository.ContentEventOutboxRepository
import ai.storyfork.content.world.client.dto.ContentEventRequest
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class LocalEventClientTest {
    private val outbox = mock(ContentEventOutboxRepository::class.java)
    private val client = LocalEventClient(outbox)

    @Test fun `save persists a new row when the key is unused`() {
        val request = ContentEventRequest("world-restriction:w:1", "content.operator.world-restricted", "owner", "world", "id", detailTitle = "이름")
        `when`(outbox.findByIdempotencyKey("world-restriction:w:1")).thenReturn(null)
        `when`(outbox.save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())).thenAnswer { it.arguments[0] }
        val saved = client.save(request)
        assertTrue(saved.created)
        verify(outbox).save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())
    }

    @Test fun `save returns the existing row when the key already exists`() {
        val existing = ContentEventOutboxEntity(UUID.randomUUID(), "content.operator.world-restricted", "owner", "world", "id", idempotencyKey = "k")
        `when`(outbox.findByIdempotencyKey("k")).thenReturn(existing)
        val saved = client.save(ContentEventRequest("k", "content.operator.world-restricted", "owner", "world", "id"))
        assertEquals(existing.id, saved.id)
        assertFalse(saved.created)
        verify(outbox, never()).save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())
    }
}
