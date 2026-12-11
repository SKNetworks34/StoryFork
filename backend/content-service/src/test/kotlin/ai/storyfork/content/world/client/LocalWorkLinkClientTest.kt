package ai.storyfork.content.world.client

import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.work.service.dto.WorkWorldLinkResponse
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class LocalWorkLinkClientTest {
    private val links = mock(WorkWorldService::class.java)
    private val client = LocalWorkLinkClient(links)
    private val world = UUID.randomUUID()

    @Test fun `link delegates args and returns the same result`() {
        val result = WorkWorldLinkResponse("work", world)
        `when`(links.link("work", "owner", world)).thenReturn(result)
        assertSame(result, client.link("work", "owner", world))
        verify(links).link("work", "owner", world)
    }

    @Test fun `linkedWorldId delegates args and returns the same result`() {
        `when`(links.linkedWorldId("work", "owner")).thenReturn(world)
        assertEquals(world, client.linkedWorldId("work", "owner"))
        verify(links).linkedWorldId("work", "owner")
    }

    @Test fun `linkedWorkIds delegates args and returns the same result`() {
        val result = mapOf(world to "work")
        `when`(links.linkedWorkIds(listOf(world))).thenReturn(result)
        assertSame(result, client.linkedWorkIds(listOf(world)))
        verify(links).linkedWorkIds(listOf(world))
    }
}
