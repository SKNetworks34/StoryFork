package ai.storyfork.content.world.controller

import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.work.service.dto.WorkWorldLinkResponse
import ai.storyfork.content.world.client.EventClient
import ai.storyfork.content.world.client.WorkAccessClient
import ai.storyfork.content.world.client.WorkLinkClient
import ai.storyfork.content.preprocessing.ManuscriptBuildFinished
import ai.storyfork.content.preprocessing.service.PreprocessingService
import ai.storyfork.content.world.client.dto.ContentEventRequest
import ai.storyfork.content.world.client.dto.ContentEventResponse
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus

/** WorldPortController가 Local 위임을 부르고 결과를 그대로 직렬화 가능한 값으로 돌린다. */
class WorldPortControllerTest {
    private val links = mock(WorkLinkClient::class.java)
    private val access = mock(WorkAccessClient::class.java)
    private val events = mock(EventClient::class.java)
    private val preprocessing = mock(PreprocessingService::class.java)
    private val controller = WorldPortController(links, access, events, preprocessing)
    private val workId = "work"
    private val world = UUID.randomUUID()
    private val owned = WorkAccessResult(workId, "owner", "제목", "", 1, "legacy", "public", false, false, null)

    @Test fun `link and linkedWorldId delegate`() {
        val linked = WorkWorldLinkResponse(workId, world)
        `when`(links.link(workId, "owner", world)).thenReturn(linked)
        `when`(links.linkedWorldId(workId, "owner")).thenReturn(world)
        assertSame(linked, controller.link(workId, "owner", WorldPortController.WorldLinkBody(world)))
        assertEquals(world, controller.linkedWorldId(workId, "owner").worldId)
    }

    @Test fun `access get and own delegate`() {
        `when`(access.get(workId)).thenReturn(owned)
        `when`(access.own(workId, "owner")).thenReturn(owned)
        assertSame(owned, controller.access(workId, null))
        assertSame(owned, controller.access(workId, "owner"))
    }

    @Test fun `worldStudioId sample link and maps delegate`() {
        `when`(access.worldStudioId(workId)).thenReturn(world)
        `when`(access.lastPublishedOfPublicWorks(listOf(workId))).thenReturn(mapOf(workId to 3))
        `when`(access.existsByCodeAndActiveTrue("genre-01")).thenReturn(true)
        assertEquals(world, controller.worldStudioId(workId).worldId)
        controller.recordSampleWorldLink(workId, WorldPortController.WorldLinkBody(world))
        verify(access).recordSampleWorldLink(workId, world)
        assertEquals(mapOf(workId to 3), controller.lastPublishedOfPublicWorks(listOf(workId)))
        assertEquals(true, controller.existsByCodeAndActiveTrue("genre-01").active)
    }

    @Test fun `published episodes and list delegate`() {
        val published = PublishedEpisodeListResponse(emptyList())
        val episodes = EpisodeListResponse(emptyList())
        `when`(access.publishedEpisodes(workId)).thenReturn(published)
        `when`(access.list(workId, "owner", true)).thenReturn(episodes)
        assertSame(published, controller.publishedEpisodes(workId))
        assertSame(episodes, controller.list(workId, "owner", true))
    }

    @Test fun `events save returns 202 for new and 200 for existing`() {
        val request = ContentEventRequest("k", "t", "o", "world", "id")
        `when`(events.save(request)).thenReturn(ContentEventResponse(UUID.randomUUID(), true), ContentEventResponse(UUID.randomUUID(), false))
        assertEquals(HttpStatus.ACCEPTED, controller.save(request).statusCode)
        assertEquals(HttpStatus.OK, controller.save(request).statusCode)
    }

    @Test fun `linkedWorkIds on WorkLinkClient delegates`() {
        `when`(links.linkedWorkIds(listOf(world))).thenReturn(mapOf(world to workId))
        assertEquals(mapOf(world to workId), controller.linkedWorkIds(listOf(world)))
    }

    @Test fun `continue update delegates to preprocessing`() {
        val finished = ManuscriptBuildFinished(UUID.randomUUID(), 2, workId, world, UUID.randomUUID())
        controller.continueManuscriptBuildUpdate(finished)
        verify(preprocessing).continueUpdate(finished)
    }

    @Test fun `build snapshot ports and cover map delegate`() {
        `when`(access.episodeIds(workId)).thenReturn(mapOf(1 to "e1"))
        `when`(access.publishedBuildEpisodes(workId)).thenReturn(emptyList())
        `when`(access.replacementContentVersions(workId, mapOf(1 to "v"))).thenReturn(mapOf(1 to "v"))
        `when`(access.worksWithCover(listOf(workId))).thenReturn(setOf(workId))
        assertEquals(mapOf(1 to "e1"), controller.episodeIds(workId))
        assertEquals(emptyList<Any>(), controller.publishedBuildEpisodes(workId))
        assertEquals(mapOf(1 to "v"), controller.replacementContentVersions(workId, mapOf(1 to "v")))
        assertEquals(setOf(workId), controller.worksWithCover(listOf(workId)))
    }
}
