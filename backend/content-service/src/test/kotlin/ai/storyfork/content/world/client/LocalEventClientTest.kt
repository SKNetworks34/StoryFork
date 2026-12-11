package ai.storyfork.content.world.client

import ai.storyfork.content.interest.entity.ContentEventOutboxEntity
import ai.storyfork.content.interest.repository.ContentEventOutboxRepository
import ai.storyfork.content.world.client.dto.ContentEventRequest
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.dao.DataIntegrityViolationException

class LocalEventClientTest {
    private val outbox = mock(ContentEventOutboxRepository::class.java)
    private val client = LocalEventClient(outbox)

    @Test fun `save maps every request field onto a new row when the key is unused`() {
        val request = ContentEventRequest(
            "world-restriction:w:restricted:1",
            "content.operator.world-restricted",
            "owner",
            "world",
            "id",
            detailTitle = "이름",
            detailEpisode = 3,
            detailSubject = "세계관",
            detailReason = "사유",
        )
        `when`(outbox.findByIdempotencyKey("world-restriction:w:restricted:1")).thenReturn(null)
        `when`(outbox.save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())).thenAnswer { it.arguments[0] }

        val saved = client.save(request)
        assertTrue(saved.created)

        val row = ArgumentCaptor.forClass(ContentEventOutboxEntity::class.java)
        verify(outbox).save(row.capture() ?: ContentEventOutboxEntity())
        assertEquals("content.operator.world-restricted", row.value.type)
        assertEquals("owner", row.value.recipientId)
        assertEquals("world", row.value.targetType)
        assertEquals("id", row.value.targetId)
        assertEquals("이름", row.value.detailTitle)
        assertEquals(3, row.value.detailEpisode)
        assertEquals("세계관", row.value.detailSubject)
        assertEquals("사유", row.value.detailReason)
        assertEquals("world-restriction:w:restricted:1", row.value.idempotencyKey)
        assertEquals(saved.id, row.value.id)
    }

    @Test fun `save with a null key always inserts and never looks up`() {
        val request = ContentEventRequest(null, "t", "owner", "world", "id", detailTitle = "이름")
        `when`(outbox.save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())).thenAnswer { it.arguments[0] }

        assertTrue(client.save(request).created)
        assertTrue(client.save(request).created)
        verify(outbox, never()).findByIdempotencyKey(any() ?: "")
        verify(outbox, times(2)).save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())
        val row = ArgumentCaptor.forClass(ContentEventOutboxEntity::class.java)
        verify(outbox, times(2)).save(row.capture() ?: ContentEventOutboxEntity())
        assertNull(row.allValues[0].idempotencyKey)
        assertNull(row.allValues[1].idempotencyKey)
    }

    @Test fun `save returns the existing row when the key already exists`() {
        val existing = ContentEventOutboxEntity(UUID.randomUUID(), "content.operator.world-restricted", "owner", "world", "id", idempotencyKey = "k")
        `when`(outbox.findByIdempotencyKey("k")).thenReturn(existing)
        val saved = client.save(ContentEventRequest("k", "content.operator.world-restricted", "owner", "world", "id"))
        assertEquals(existing.id, saved.id)
        assertFalse(saved.created)
        verify(outbox, never()).save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity())
    }

    @Test fun `save re-reads the existing row when a concurrent insert hits UNIQUE`() {
        val existing = ContentEventOutboxEntity(UUID.randomUUID(), "t", "owner", "world", "id", idempotencyKey = "race")
        `when`(outbox.findByIdempotencyKey("race")).thenReturn(null, existing)
        `when`(outbox.save(any(ContentEventOutboxEntity::class.java) ?: ContentEventOutboxEntity()))
            .thenThrow(DataIntegrityViolationException("idempotency_key"))

        val saved = client.save(ContentEventRequest("race", "t", "owner", "world", "id"))
        assertEquals(existing.id, saved.id)
        assertFalse(saved.created)
        verify(outbox, times(2)).findByIdempotencyKey("race")
    }
}
