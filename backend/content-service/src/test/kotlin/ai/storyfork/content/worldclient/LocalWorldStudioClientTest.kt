package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildService
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.WorldCoverService
import ai.storyfork.content.world.service.WorldStudioService
import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.studio.entity.StudioWorld
import ai.storyfork.content.world.studio.repository.StudioWorldRepository
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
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
    private val build = mock(ManuscriptBuildService::class.java)
    private val client = LocalWorldStudioClient(studio, studios, covers, build)

    private val world = UUID.randomUUID()
    private val subject = UUID.randomUUID()
    private val card = UUID.randomUUID()
    private val revision = UUID.randomUUID()
    private val draft = mock(WorldDraftResponse::class.java)
    private val summary = mock(WorldRevisionSummaryResponse::class.java)
    private val cover = WorldCoverImage(byteArrayOf(1), "image/png")
    private val request = CreateWorldRequest("n", "", world)
    private val edit = mock(EditWorldDraftRequest::class.java)
    private val buildRequest = ManuscriptBuildRequest(world, "k", true)
    private val buildStatus = mock(ManuscriptBuildResponse::class.java)
    private val input = mock(ManuscriptBuildInput::class.java)

    @Test
    fun `studio repository methods delegate with the same arguments`() {
        val row = mock(StudioWorld::class.java)
        `when`(studios.findById(world)).thenReturn(Optional.of(row))
        `when`(studios.worldCounts()).thenReturn(listOf(arrayOf("genre-01", 2)))
        assertSame(row, client.findById(world).get())
        val counts = client.worldCounts()
        assertEquals(1, counts.size)
        assertEquals("genre-01", counts[0][0])
        assertEquals(2, counts[0][1])
        verify(studios).findById(world)
        verify(studios).worldCounts()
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
    fun `cover and manuscript build methods delegate with the same arguments`() {
        val excluded = setOf(ManuscriptBuildVersion(1, "v"))
        `when`(covers.read(world, subject, null)).thenReturn(cover)
        `when`(build.matches("id", subject, buildRequest)).thenReturn(true)
        `when`(build.status(world, subject)).thenReturn(buildStatus)
        `when`(build.freeze("w", subject.toString())).thenReturn(input)
        `when`(build.freezeUpdate("w", excluded, null)).thenReturn(input)
        assertSame(cover, client.read(world, subject))
        assertTrue(client.matches("id", subject, buildRequest))
        assertSame(buildStatus, client.status(world, subject))
        assertSame(input, client.freeze("w", subject.toString()))
        assertSame(input, client.freezeUpdate("w", excluded))
        client.prepare(world, "w", subject, buildRequest, input)
        client.prepareUpdate(world, "w", subject, buildRequest, input)
        client.failQueued(world, subject, "AI_INTAKE_FAILED")
        verify(covers).read(world, subject, null)
        verify(build).matches("id", subject, buildRequest)
        verify(build).status(world, subject)
        verify(build).freeze("w", subject.toString())
        verify(build).freezeUpdate("w", excluded, null)
        verify(build).prepare(world, "w", subject, buildRequest, input)
        verify(build).prepareUpdate(world, "w", subject, buildRequest, input)
        verify(build).failQueued(world, subject, "AI_INTAKE_FAILED")
    }
}
