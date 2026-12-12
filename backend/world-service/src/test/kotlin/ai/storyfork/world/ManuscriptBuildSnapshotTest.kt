package ai.storyfork.world

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.dto.PublishedBuildEpisode
import ai.storyfork.world.service.ManuscriptBuildSnapshot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

class ManuscriptBuildSnapshotTest {
    private val access = mock(WorkAccessClient::class.java)
    private val service = ManuscriptBuildSnapshot(access)

    @Test fun `four unpublished saved episodes preserve original IDs and do not read unsaved draft`() {
        `when`(access.manuscriptBuildSources("work", "owner")).thenReturn(
            (1..4).map { PublishedBuildEpisode(it, "episode-$it", "saved-$it", "saved-$it", "${it}화", "저장된 원문 $it") },
        )
        val input = service.read("work", "owner")
        assertEquals((1..4).toList(), input.episodes.map { it.number })
        assertEquals("saved-1", input.episodes.first().versionId)
        assertEquals("episode-1", input.episodes.first().episodeId)
        assertEquals("저장된 원문 1", input.episodes.first().body)
        verify(access, times(1)).manuscriptBuildSources("work", "owner")
        verifyNoMoreInteractions(access)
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
        `when`(access.manuscriptBuildSources("work", "owner")).thenThrow(ContentFailure(422, "저장한 회차가 있어야 세계관을 만들 수 있어요."))
        assertEquals(422, assertThrows(ContentFailure::class.java) { service.read("work", "owner") }.status)
    }
}
