package ai.storyfork.content.world

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.episode.service.dto.*
import ai.storyfork.content.episode_version.service.dto.VersionResponse
import ai.storyfork.content.world.client.WorkAccessClient
import ai.storyfork.content.world.client.dto.PublishedBuildEpisode
import ai.storyfork.content.world.service.ManuscriptBuildSnapshot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

class ManuscriptBuildSnapshotTest {
    private val access = mock(WorkAccessClient::class.java)
    private val manager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(org.mockito.ArgumentMatchers.any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val service = ManuscriptBuildSnapshot(access, TransactionTemplate(manager))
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
        verify(access).list("work", "owner")
        verify(access).episodeIds("work")
    }

    @Test fun `the empty draft that publishing leaves after the last saved episode is not part of the snapshot`() {
        `when`(access.list("work", "owner")).thenReturn(EpisodeListResponse((1..3).map(::row) + row(4).copy(versions = emptyList())))
        val input = service.read("work", "owner")
        assertEquals((1..3).toList(), input.episodes.map { it.number })
    }

    @Test fun `an unsaved episode in the middle is 422 and names the episode`() {
        `when`(access.list("work", "owner")).thenReturn(EpisodeListResponse(listOf(row(1), row(2).copy(versions = emptyList()), row(3))))
        val failure = assertThrows(ContentFailure::class.java) { service.read("work", "owner") }
        assertEquals(422, failure.status)
        assertTrue(failure.message.contains("2화"), failure.message)
    }

    @Test fun `a work with nothing saved is 422 instead of an empty snapshot`() {
        `when`(access.list("work", "owner")).thenReturn(EpisodeListResponse(listOf(row(1).copy(versions = emptyList()))))
        assertEquals(422, assertThrows(ContentFailure::class.java) { service.read("work", "owner") }.status)
    }

    @Test fun `inherited episodes are not treated as this initial import and are 422`() {
        `when`(access.list("work", "owner")).thenReturn(EpisodeListResponse(listOf(row(1).copy(inherited = true), row(2))))
        assertEquals(422, assertThrows(ContentFailure::class.java) { service.read("work", "owner") }.status)
    }

    private fun published() {
        `when`(access.publishedBuildEpisodes("work")).thenReturn(
            listOf(
                PublishedBuildEpisode(1, "episode-1", "pv-1", "saved-1", "1화 발행", "발행된 원문 1"),
                PublishedBuildEpisode(4, "episode-4", "pv-4", "saved-4", "4화 발행", "발행된 원문 4"),
                PublishedBuildEpisode(5, "episode-5", "pv-5", "saved-5", "5화 발행", "발행된 원문 5"),
            ),
        )
    }

    @Test fun `published reads only the bodies selected by number and content version id`() {
        published()
        val wanted = mapOf(4 to "saved-4", 5 to "saved-5")
        val input = checkNotNull(service.readPublished("work") { number, version -> wanted[number] == version })
        assertEquals(listOf(4, 5), input.episodes.map { it.number })
        assertEquals(listOf("episode-4", "episode-5"), input.episodes.map { it.episodeId })
        assertEquals(listOf("saved-4", "saved-5"), input.episodes.map { it.versionId })
        assertEquals(listOf("4화 발행", "5화 발행"), input.episodes.map { it.title })
        assertEquals("발행된 원문 4", input.episodes.first().body)
        verify(access).publishedBuildEpisodes("work")
        verify(access, never()).list("work", "owner")
    }

    @Test fun `the same published versions freeze to equal input and nothing wanted is null`() {
        published()
        assertEquals(service.readPublished("work") { number, _ -> number >= 4 }, service.readPublished("work") { number, _ -> number >= 4 })
        assertNull(service.readPublished("work") { number, version -> number == 4 && version == "old-4" })
    }

    @Test fun `replacement candidates use frozen content ids with a successfully applied replacement event`() {
        published()
        val input = checkNotNull(service.readPublished("work") { number, _ -> number >= 4 })
        `when`(access.replacementContentVersions("work", mapOf(4 to "saved-4", 5 to "saved-5"))).thenReturn(mapOf(5 to "saved-5"))
        assertEquals(mapOf(5 to "saved-5"), service.replacements("work", input))
        `when`(access.replacementContentVersions("work", mapOf(4 to "saved-4", 5 to "old-5"))).thenReturn(emptyMap())
        assertEquals(emptyMap<Int, String>(), service.replacements("work", input.copy(episodes = listOf(input.episodes.last().copy(versionId = "old-5")))))
        `when`(access.replacementContentVersions("work", mapOf(4 to "saved-4", 5 to "saved-5"))).thenReturn(mapOf(4 to "saved-4"))
        assertEquals(mapOf(4 to "saved-4"), service.replacements("work", input))
    }
}
