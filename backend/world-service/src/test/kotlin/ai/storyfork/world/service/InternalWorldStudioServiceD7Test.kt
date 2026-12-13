package ai.storyfork.world.service

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.EventClient
import ai.storyfork.world.client.EventSaveFailure
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.client.dto.ContentEventResponse
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldDraftRepository
import ai.storyfork.world.studio.repository.WorldRevisionRepository
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus

class InternalWorldStudioServiceD7Test {
    private fun anyEvent(): ContentEventRequest {
        org.mockito.Mockito.any(ContentEventRequest::class.java)
        return request
    }
    private val worlds = mock(StudioWorldRepository::class.java)
    private val revisions = mock(WorldRevisionRepository::class.java)
    private val drafts = mock(WorldDraftRepository::class.java)
    private val links = mock(WorkLinkClient::class.java)
    private val events = mock(EventClient::class.java)
    private val manager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val service = InternalWorldStudioService(worlds, revisions, drafts, links, events, manager)
    private val worldId = UUID.randomUUID()
    private val request = ContentEventRequest("world-restriction:$worldId:restricted:1", "t", "o", "world", worldId.toString())

    @BeforeEach
    fun prepareMocks() {
        reset(worlds, revisions, drafts, links, events)
        `when`(links.linkedWorkIds(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(emptyMap())
    }

    @Test fun `transient failures retry then keep restriction with 502`() {
        `when`(events.save(request)).thenThrow(
            EventSaveFailure(false, 503),
            EventSaveFailure(false, 503),
            EventSaveFailure(false, 503),
        )
        val error = assertThrows(ContentFailure::class.java) { service.saveEventOrRevert(worldId, false, request) }
        assertEquals(502, error.status)
        verify(events, times(3)).save(request)
        verifyNoMoreInteractions(worlds)
    }

    @Test fun `definitive 4xx reverts restriction when change id matches`() {
        val changeId = UUID.randomUUID()
        val world = StudioWorld(id = worldId, ownerSubject = UUID.randomUUID()).also {
            it.restricted = true
            it.restrictionChangeId = changeId
        }
        `when`(events.save(request)).thenThrow(EventSaveFailure(true, 422))
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(world)).thenReturn(world)
        val error = assertThrows(ContentFailure::class.java) {
            service.saveEventOrRevert(worldId, false, request, changeId)
        }
        assertEquals(422, error.status)
        assertEquals(false, world.restricted)
        assertNull(world.restrictionChangeId)
        assertNull(world.restrictionChangedAt)
        assertNull(world.restrictionNotifyKey)
        assertTrue(error.message!!.contains("취소"), error.message)
        verify(worlds).lockLive(worldId)
        verify(worlds).saveAndFlush(world)
    }

    @Test fun `late definitive 4xx does not revert newer restriction change`() {
        val attemptA = UUID.randomUUID()
        val attemptC = UUID.randomUUID()
        val world = StudioWorld(id = worldId, ownerSubject = UUID.randomUUID()).also {
            it.restricted = false
            it.restrictionChangeId = attemptC
            it.restrictionNotifyKey = "world-restriction:$worldId:unrestricted:2"
        }
        `when`(events.save(request)).thenThrow(EventSaveFailure(true, 422))
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(world)).thenReturn(world)
        val error = assertThrows(ContentFailure::class.java) {
            service.saveEventOrRevert(worldId, true, request, attemptA)
        }
        assertEquals(false, world.restricted)
        assertEquals(attemptC, world.restrictionChangeId)
        assertEquals("world-restriction:$worldId:unrestricted:2", world.restrictionNotifyKey)
        assertTrue(error.message!!.contains("유지"), error.message)
        assertTrue(!error.message!!.contains("취소"), error.message)
    }

    @Test fun `success on second attempt stops retrying`() {
        val changeId = UUID.randomUUID()
        val world = StudioWorld(id = worldId, ownerSubject = UUID.randomUUID()).also {
            it.restrictionChangeId = changeId
            it.restrictionNotifyKey = request.idempotencyKey
        }
        `when`(events.save(request))
            .thenThrow(EventSaveFailure(false, 503))
            .thenReturn(ContentEventResponse(UUID.randomUUID(), true))
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(world)).thenReturn(world)
        service.saveEventOrRevert(worldId, false, request, changeId)
        verify(events, times(2)).save(request)
        assertNull(world.restrictionNotifyKey)
    }

    @Test fun `502 then same-direction retry re-saves notification when notify key pending`() {
        val owner = UUID.randomUUID()
        val pendingKey = "world-restriction:$worldId:restricted:99"
        val world = StudioWorld(id = worldId, ownerSubject = owner).also {
            it.restricted = true
            it.restrictionChangeId = UUID.randomUUID()
            it.restrictionChangedAt = Instant.ofEpochMilli(99)
            it.restrictionNotifyKey = pendingKey
        }
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(any())).thenAnswer { (it.arguments[0] as StudioWorld) }
        `when`(drafts.findById(worldId)).thenReturn(java.util.Optional.empty())
        `when`(events.save(anyEvent())).thenReturn(ContentEventResponse(UUID.randomUUID(), true))

        service.restrict(worldId, true)

        verify(events, times(1)).save(
            ContentEventRequest(
                pendingKey,
                "content.operator.world-restricted",
                owner.toString(),
                "world",
                worldId.toString(),
            ),
        )
        assertNull(world.restrictionNotifyKey)
    }

    @Test fun `first restrict 502 leaves notify key for retry`() {
        val owner = UUID.randomUUID()
        val world = StudioWorld(id = worldId, ownerSubject = owner)
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(any())).thenAnswer { (it.arguments[0] as StudioWorld) }
        `when`(drafts.findById(worldId)).thenReturn(java.util.Optional.empty())
        `when`(events.save(anyEvent())).thenThrow(
            EventSaveFailure(false, 503),
            EventSaveFailure(false, 503),
            EventSaveFailure(false, 503),
        )

        val error = assertThrows(ContentFailure::class.java) { service.restrict(worldId, true) }
        assertEquals(502, error.status)
        assertTrue(world.restricted)
        assertTrue(world.restrictionNotifyKey != null)
    }

    @Test fun `unchanged retransmit definitive 4xx keeps restriction wording`() {
        `when`(events.save(request)).thenThrow(EventSaveFailure(true, 422))
        val error = assertThrows(ContentFailure::class.java) {
            service.saveEventOrRevert(worldId, true, request, changeId = null)
        }
        assertEquals(422, error.status)
        assertTrue(error.message!!.contains("제한은 유지"), error.message)
        verifyNoMoreInteractions(worlds)
    }

    @Test fun `restrict succeeds even when linked-work lookup fails after commit`() {
        val owner = UUID.randomUUID()
        val world = StudioWorld(id = worldId, ownerSubject = owner)
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(any())).thenAnswer { (it.arguments[0] as StudioWorld) }
        `when`(drafts.findById(worldId)).thenReturn(java.util.Optional.empty())
        `when`(events.save(anyEvent())).thenReturn(ContentEventResponse(UUID.randomUUID(), true))
        `when`(links.linkedWorkIds(org.mockito.ArgumentMatchers.anyCollection()))
            .thenThrow(ContentFailure(502, "Content 연동에 실패했습니다."))

        val response = service.restrict(worldId, true)

        assertEquals(true, response.restricted)
        assertEquals(worldId, response.worldId)
        assertNull(response.linkedWorkId)
        assertTrue(world.restricted)
    }

    @Test fun `list surfaces Content failure from linked-work lookup`() {
        val world = StudioWorld(id = worldId, ownerSubject = UUID.randomUUID())
        `when`(worlds.listForOperations()).thenReturn(listOf(world))
        `when`(revisions.findAllById(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(emptyList())
        `when`(drafts.findAllById(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(emptyList())
        `when`(links.linkedWorkIds(org.mockito.ArgumentMatchers.anyCollection()))
            .thenThrow(ContentFailure(502, "Content 연동에 실패했습니다."))

        val error = assertThrows(ContentFailure::class.java) { service.list() }
        assertEquals(502, error.status)
    }

    @Test fun `definitive 4xx restores prior notify metadata when change id matches`() {
        val changeId = UUID.randomUUID()
        val priorKey = "world-restriction:$worldId:unrestricted:1"
        val priorChangeId = UUID.randomUUID()
        val priorAt = Instant.ofEpochMilli(1)
        val world = StudioWorld(id = worldId, ownerSubject = UUID.randomUUID()).also {
            it.restricted = true
            it.restrictionChangeId = changeId
            it.restrictionChangedAt = Instant.ofEpochMilli(99)
            it.restrictionNotifyKey = request.idempotencyKey
        }
        `when`(events.save(request)).thenThrow(EventSaveFailure(true, 422))
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(world)).thenReturn(world)
        val error = assertThrows(ContentFailure::class.java) {
            service.saveEventOrRevert(
                worldId, previous = false, request = request, changeId = changeId,
                previousChangeId = priorChangeId, previousChangedAt = priorAt, previousNotifyKey = priorKey,
            )
        }
        assertEquals(422, error.status)
        assertEquals(false, world.restricted)
        assertEquals(priorChangeId, world.restrictionChangeId)
        assertEquals(priorAt, world.restrictionChangedAt)
        assertEquals(priorKey, world.restrictionNotifyKey)
        assertTrue(error.message!!.contains("취소"), error.message)
    }

}