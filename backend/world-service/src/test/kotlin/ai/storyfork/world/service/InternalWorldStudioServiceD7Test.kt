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
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus

class InternalWorldStudioServiceD7Test {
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

    @Test fun `definitive 4xx reverts restriction`() {
        val world = StudioWorld(id = worldId, ownerSubject = UUID.randomUUID()).also { it.restricted = true }
        `when`(events.save(request)).thenThrow(EventSaveFailure(true, 422))
        `when`(worlds.lockLive(worldId)).thenReturn(world)
        `when`(worlds.saveAndFlush(world)).thenReturn(world)
        val error = assertThrows(ContentFailure::class.java) { service.saveEventOrRevert(worldId, false, request) }
        assertEquals(422, error.status)
        assertEquals(false, world.restricted)
        verify(worlds).lockLive(worldId)
        verify(worlds).saveAndFlush(world)
    }

    @Test fun `success on second attempt stops retrying`() {
        `when`(events.save(request))
            .thenThrow(EventSaveFailure(false, 503))
            .thenReturn(ContentEventResponse(UUID.randomUUID(), true))
        service.saveEventOrRevert(worldId, false, request)
        verify(events, times(2)).save(request)
        verifyNoMoreInteractions(worlds)
    }
}
