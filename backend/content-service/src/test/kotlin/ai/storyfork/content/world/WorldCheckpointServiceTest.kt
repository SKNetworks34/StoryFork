package ai.storyfork.content.world

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.world.service.WorldCheckpointService
import ai.storyfork.content.world.service.WorldService
import ai.storyfork.content.worldclient.LegacyWorldClient
import ai.storyfork.content.work.service.WorkAccessService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class WorldCheckpointServiceTest {
    private val access = mock(WorkAccessService::class.java)
    private val worlds = mock(WorldService::class.java)
    private val legacy = mock(LegacyWorldClient::class.java)
    private val service = WorldCheckpointService(access, worlds, legacy)

    @Test
    fun `a caller who does not own the work never reaches the checkpoint repository`() {
        `when`(access.own("w", "other")).thenThrow(ContentFailure(404, "작품을 찾을 수 없어요."))
        assertEquals(404, assertThrows(ContentFailure::class.java) { service.list("w", "other") }.status)
        verify(legacy, never()).listCheckpoints("w")
    }
}
