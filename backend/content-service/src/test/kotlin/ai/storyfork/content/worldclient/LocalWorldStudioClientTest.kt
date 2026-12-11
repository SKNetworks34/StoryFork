package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.WorldCoverService
import ai.storyfork.content.world.service.WorldStudioService
import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.PublicationRequest
import ai.storyfork.content.world.service.dto.PublicationResponse
import ai.storyfork.content.world.service.dto.SaveWorldRequest
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.service.dto.WorldStudioSummaryResponse
import ai.storyfork.content.world.studio.entity.StudioWorld
import ai.storyfork.content.world.studio.repository.StudioWorldRepository
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** LocalWorldStudioClient가 원래 서비스·리포지토리에 같은 인자로 위임하고 결과를 그대로 돌려준다. */
class LocalWorldStudioClientTest {
    private val studio = mock(WorldStudioService::class.java)
    private val studios = mock(StudioWorldRepository::class.java)
    private val covers = mock(WorldCoverService::class.java)
    private val client = LocalWorldStudioClient(studio, studios, covers)

    private val world = UUID.randomUUID()
    private val subject = UUID.randomUUID()
    private val card = UUID.randomUUID()
    private val revision = UUID.randomUUID()
    private val draft = mock(WorldDraftResponse::class.java)
    private val summary = mock(WorldRevisionSummaryResponse::class.java)
    private val cover = WorldCoverImage(byteArrayOf(1), "image/png")
    private val request = CreateWorldRequest("n", "", world)
    private val edit = mock(EditWorldDraftRequest::class.java)

    @Test
    fun `ownerSubject and worldCounts return serializable values`() {
        val row = StudioWorld(world, subject)
        `when`(studios.findById(world)).thenReturn(Optional.of(row))
        `when`(studios.worldCounts()).thenReturn(listOf(arrayOf("genre-01", 2)))
        assertEquals(subject, client.ownerSubject(world))
        assertEquals(mapOf("genre-01" to 2), client.worldCounts())
        verify(studios).findById(world)
        verify(studios).worldCounts()
    }

    @Test
    fun `ownerSubject is null for deleted worlds`() {
        val row = StudioWorld(world, subject, deletedAt = java.time.Instant.now())
        `when`(studios.findById(world)).thenReturn(Optional.of(row))
        assertNull(client.ownerSubject(world))
    }

    @Test
    fun `WorldStudioService methods delegate with the same arguments`() {
        `when`(studio.create(subject, request)).thenReturn(draft)
        `when`(studio.edit(world, subject, edit, false)).thenReturn(draft)
        `when`(studio.hasCard(world, subject, card)).thenReturn(true)
        `when`(studio.draft(world, subject, 3, false, false)).thenReturn(draft)
        `when`(studio.revisionSummary(world, subject, revision)).thenReturn(summary)
        assertSame(draft, client.create(subject, request))
        assertSame(draft, client.edit(world, subject, edit))
        assertTrue(client.hasCard(world, subject, card))
        assertSame(draft, client.draft(world, subject, 3))
        assertSame(summary, client.revisionSummary(world, subject, revision))
        client.delete(world, subject, false)
        verify(studio).create(subject, request)
        verify(studio).edit(world, subject, edit, false)
        verify(studio).hasCard(world, subject, card)
        verify(studio).draft(world, subject, 3, false, false)
        verify(studio).revisionSummary(world, subject, revision)
        verify(studio).delete(world, subject, false)
    }

    @Test
    fun `cover read delegates with the same arguments`() {
        `when`(covers.read(world, subject, null)).thenReturn(cover)
        assertSame(cover, client.read(world, subject))
        verify(covers).read(world, subject, null)
    }

    @Test
    fun `MCP WorldStudio methods delegate with the same arguments`() {
        val rows = listOf(mock(WorldStudioSummaryResponse::class.java))
        val saved = mock(WorldRevisionResponse::class.java)
        val publication = mock(PublicationResponse::class.java)
        val summaries = listOf(summary)
        val save = SaveWorldRequest(1, "key")
        val pub = PublicationRequest("public", "genre-01")
        `when`(studio.list(subject)).thenReturn(rows)
        `when`(studio.save(world, subject, save)).thenReturn(saved)
        `when`(studio.publication(world, subject, pub)).thenReturn(publication)
        `when`(studio.revisionSummaries(world, subject)).thenReturn(summaries)
        `when`(studio.revision(world, subject, revision)).thenReturn(saved)
        assertSame(rows, client.list(subject))
        assertSame(saved, client.save(world, subject, save))
        assertSame(publication, client.publication(world, subject, pub))
        assertSame(summaries, client.revisionSummaries(world, subject))
        assertSame(saved, client.revision(world, subject, revision))
        verify(studio).list(subject)
        verify(studio).save(world, subject, save)
        verify(studio).publication(world, subject, pub)
        verify(studio).revisionSummaries(world, subject)
        verify(studio).revision(world, subject, revision)
    }
}
