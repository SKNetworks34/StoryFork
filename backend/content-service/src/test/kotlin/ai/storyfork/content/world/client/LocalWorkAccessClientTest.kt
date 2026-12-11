package ai.storyfork.content.world.client

import ai.storyfork.content.episode.service.EpisodeService
import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.PublicationService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.repository.GenreRepository
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class LocalWorkAccessClientTest {
    private val access = mock(WorkAccessService::class.java)
    private val works = mock(WorkRepository::class.java)
    private val publication = mock(PublicationService::class.java)
    private val episodes = mock(EpisodeService::class.java)
    private val genres = mock(GenreRepository::class.java)
    private val client = LocalWorkAccessClient(access, works, publication, episodes, genres)
    private val world = UUID.randomUUID()
    private val work = WorkEntity(id = "work", ownerId = "owner", title = "제목", worldStudioId = world)
    private val owned = WorkAccessResult("work", "owner", "제목", "", 1, "legacy", "public", false, false, null)

    @Test fun `get delegates args and returns the same result`() {
        `when`(access.get("work")).thenReturn(owned)
        assertSame(owned, client.get("work"))
        verify(access).get("work")
    }

    @Test fun `own delegates args and returns the same result`() {
        `when`(access.own("work", "owner")).thenReturn(owned)
        assertSame(owned, client.own("work", "owner"))
        verify(access).own("work", "owner")
    }

    @Test fun `findById delegates args and returns the same result`() {
        val result = Optional.of(work)
        `when`(works.findById("work")).thenReturn(result)
        assertSame(result, client.findById("work"))
        verify(works).findById("work")
    }

    @Test fun `saveAndFlush delegates args and returns the same result`() {
        `when`(works.saveAndFlush(work)).thenReturn(work)
        assertSame(work, client.saveAndFlush(work))
        verify(works).saveAndFlush(work)
    }

    @Test fun `findAllByWorldStudioIdIn delegates args and returns the same result`() {
        val result = listOf(work)
        `when`(works.findAllByWorldStudioIdIn(listOf(world))).thenReturn(result)
        assertSame(result, client.findAllByWorldStudioIdIn(listOf(world)))
        verify(works).findAllByWorldStudioIdIn(listOf(world))
    }

    @Test fun `lastPublishedOfPublicWorks delegates args and returns the same result`() {
        val result = listOf(arrayOf<Any>("work", 3))
        `when`(works.lastPublishedOfPublicWorks(listOf("work"))).thenReturn(result)
        assertSame(result, client.lastPublishedOfPublicWorks(listOf("work")))
        verify(works).lastPublishedOfPublicWorks(listOf("work"))
    }

    @Test fun `publishedEpisodes delegates args and returns the same result`() {
        val result = PublishedEpisodeListResponse(emptyList())
        `when`(publication.publishedEpisodes("work")).thenReturn(result)
        assertSame(result, client.publishedEpisodes("work"))
        verify(publication).publishedEpisodes("work")
    }

    @Test fun `list delegates args and returns the same result`() {
        val result = EpisodeListResponse(emptyList())
        `when`(episodes.list("work", "owner", false)).thenReturn(result)
        assertSame(result, client.list("work", "owner"))
        verify(episodes).list("work", "owner", false)
    }

    @Test fun `existsByCodeAndActiveTrue delegates args and returns the same result`() {
        `when`(genres.existsByCodeAndActiveTrue("genre-01")).thenReturn(true)
        assertTrue(client.existsByCodeAndActiveTrue("genre-01"))
        verify(genres).existsByCodeAndActiveTrue("genre-01")
    }
}
