package ai.storyfork.content.world.client

import ai.storyfork.content.attachment.repository.ContentImageRepository
import ai.storyfork.content.episode.repository.EpisodeCurrentRepository
import ai.storyfork.content.episode.service.EpisodeService
import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.episode_version.repository.EpisodeVersionRepository
import ai.storyfork.content.publication.repository.PublicationEventRepository
import ai.storyfork.content.publication.service.PublicationService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.repository.GenreRepository
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.world.service.WorldService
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
    private val current = mock(EpisodeCurrentRepository::class.java)
    private val versions = mock(EpisodeVersionRepository::class.java)
    private val publications = mock(PublicationEventRepository::class.java)
    private val images = mock(ContentImageRepository::class.java)
    private val legacyWorlds = mock(WorldService::class.java)
    private val client = LocalWorkAccessClient(access, works, publication, episodes, genres, current, versions, publications, images, legacyWorlds)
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

    @Test fun `worldStudioId returns only the linked studio id`() {
        `when`(works.findById("work")).thenReturn(Optional.of(work))
        assertEquals(world, client.worldStudioId("work"))
        verify(works).findById("work")
    }

    @Test fun `recordSampleWorldLink sets worldStudioId and flushes`() {
        `when`(works.findById("work")).thenReturn(Optional.of(work))
        `when`(works.saveAndFlush(work)).thenReturn(work)
        client.recordSampleWorldLink("work", world)
        assertEquals(world, work.worldStudioId)
        verify(works).saveAndFlush(work)
    }

    @Test fun `lastPublishedOfPublicWorks returns a map`() {
        `when`(works.lastPublishedOfPublicWorks(listOf("work"))).thenReturn(listOf(arrayOf<Any>("work", 3)))
        assertEquals(mapOf("work" to 3), client.lastPublishedOfPublicWorks(listOf("work")))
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
