package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildService
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** LocalManuscriptBuildClient가 ManuscriptBuildService에 같은 인자로 위임하고 결과를 그대로 돌려준다. */
class LocalManuscriptBuildClientTest {
    private val build = mock(ManuscriptBuildService::class.java)
    private val client = LocalManuscriptBuildClient(build)
    private val world = UUID.randomUUID()
    private val subject = UUID.randomUUID()
    private val request = ManuscriptBuildRequest(world, "k", true)
    private val status = mock(ManuscriptBuildResponse::class.java)
    private val input = mock(ManuscriptBuildInput::class.java)

    @Test
    fun `every method delegates with the same arguments and returns the same result`() {
        val excluded = setOf(ManuscriptBuildVersion(1, "v"))
        `when`(build.matches("id", subject, request)).thenReturn(true)
        `when`(build.status(world, subject)).thenReturn(status)
        `when`(build.freeze("w", subject.toString())).thenReturn(input)
        `when`(build.freezeUpdate("w", excluded, null)).thenReturn(input)
        assertTrue(client.matches("id", subject, request))
        assertSame(status, client.status(world, subject))
        assertSame(input, client.freeze("w", subject.toString()))
        assertSame(input, client.freezeUpdate("w", excluded))
        client.prepare(world, "w", subject, request, input)
        client.prepareUpdate(world, "w", subject, request, input)
        client.failQueued(world, subject, "AI_INTAKE_FAILED")
        verify(build).matches("id", subject, request)
        verify(build).status(world, subject)
        verify(build).freeze("w", subject.toString())
        verify(build).freezeUpdate("w", excluded, null)
        verify(build).prepare(world, "w", subject, request, input)
        verify(build).prepareUpdate(world, "w", subject, request, input)
        verify(build).failQueued(world, subject, "AI_INTAKE_FAILED")
    }
}
