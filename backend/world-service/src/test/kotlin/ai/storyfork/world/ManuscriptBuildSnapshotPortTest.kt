package ai.storyfork.world

import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.dto.PublishedBuildEpisode
import ai.storyfork.world.service.ManuscriptBuildSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`

/** 원고 구축 스냅샷은 Content를 한 번만 읽는다. */
class ManuscriptBuildSnapshotPortTest {
    @Test
    fun `read uses one manuscriptBuildSources call`() {
        val access = mock(WorkAccessClient::class.java)
        `when`(access.manuscriptBuildSources("work", "owner")).thenReturn(
            listOf(PublishedBuildEpisode(1, "ep-1", "v1", "v1", "1화", "본문")),
        )
        val input = ManuscriptBuildSnapshot(access).read("work", "owner")
        assertEquals(listOf(1), input.episodes.map { it.number })
        assertEquals("ep-1", input.episodes.single().episodeId)
        verify(access, times(1)).manuscriptBuildSources("work", "owner")
        verifyNoMoreInteractions(access)
    }
}
