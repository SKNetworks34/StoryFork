package ai.storyfork.world

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.dto.DraftResponse
import ai.storyfork.world.client.dto.EpisodeListResponse
import ai.storyfork.world.client.dto.EpisodeResponse
import ai.storyfork.world.client.dto.PublishedBuildEpisode
import ai.storyfork.world.client.dto.VersionResponse
import ai.storyfork.world.service.ManuscriptBuildSnapshot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

class ManuscriptBuildSnapshotTest {
    private val access = mock(WorkAccessClient::class.java)
    private val service = ManuscriptBuildSnapshot(access)
    private fun row(number: Int) = EpisodeResponse(
        number, DraftResponse("미저장 제목", "미저장 원문", 4),
        listOf(VersionResponse("saved-$number", "${number}화", "저장된 원문 $number", 3, number, "2026-11-17T00:00:00Z")),
        null, false, null,
    )
    init {
        `when`(access.episodeIds("work")).thenReturn((1..4).associateWith { "episode-$it" })
    }

    @Test fun `four unpublished saved episodes preserve original IDs and do not read unsaved draft`() {
        `when`(access.list("work", "owner")).thenReturn(EpisodeListResponse((1..4).map(::row)))
        val input = service.read("work", "owner")
        assertEquals((1..4).toList(), input.episodes.map { it.number })
        assertEquals("saved-1", input.episodes.first().versionId)
        assertEquals("episode-1", input.episodes.first().episodeId)
        assertEquals("저장된 원문 1", input.episodes.first().body)
    }

    @Test fun `published reads only the bodies selected by number and content version id`() {
        `when`(access.publishedBuildEpisodes("work")).thenReturn(
            listOf(
                PublishedBuildEpisode(4, "episode-4", "pv-4", "saved-4", "4화 발행", "발행된 원문 4"),
                PublishedBuildEpisode(5, "episode-5", "pv-5", "saved-5", "5화 발행", "발행된 원문 5"),
            ),
        )
        val wanted = mapOf(4 to "saved-4", 5 to "saved-5")
        val input = checkNotNull(service.readPublished("work") { number, version -> wanted[number] == version })
        assertEquals(listOf(4, 5), input.episodes.map { it.number })
        assertEquals("발행된 원문 4", input.episodes.first().body)
    }

    @Test fun `replacement candidates delegate to access port`() {
        val input = service.readPublished("work") { _, _ -> true }
        // empty published → null
        `when`(access.publishedBuildEpisodes("work")).thenReturn(emptyList())
        assertNull(service.readPublished("work") { _, _ -> true })
        `when`(access.publishedBuildEpisodes("work")).thenReturn(
            listOf(PublishedBuildEpisode(4, "episode-4", "pv-4", "saved-4", "4화", "본문")),
        )
        val frozen = checkNotNull(service.readPublished("work") { _, _ -> true })
        `when`(access.replacementContentVersions("work", mapOf(4 to "saved-4"))).thenReturn(mapOf(4 to "saved-4"))
        assertEquals(mapOf(4 to "saved-4"), service.replacements("work", frozen))
    }

    @Test fun `empty saved work is 422`() {
        `when`(access.list("work", "owner")).thenReturn(EpisodeListResponse(listOf(row(1).copy(versions = emptyList()))))
        assertEquals(422, assertThrows(ContentFailure::class.java) { service.read("work", "owner") }.status)
    }
}
