package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildService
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
    private val subject = UUID.randomUUID()
    private val id = UUID.randomUUID()
    private val request = ManuscriptBuildRequest(UUID.randomUUID(), "key", true)
    private val input = mock(ManuscriptBuildInput::class.java)
    private val status = mock(ManuscriptBuildResponse::class.java)

    @Test
    fun `delegates without freeze methods`() {
        `when`(build.matches("w", subject, request)).thenReturn(true)
        `when`(build.status(id, subject)).thenReturn(status)
        assertTrue(client.matches("w", subject, request))
        assertSame(status, client.status(id, subject))
        client.requireEnabled()
        client.failQueued(id, subject, "AI_INTAKE_FAILED")
        client.prepare(id, "w", subject, request, input)
        client.prepareUpdate(id, "w", subject, request, input)
        verify(build).matches("w", subject, request)
        verify(build).status(id, subject)
        verify(build).requireEnabled()
        verify(build).failQueued(id, subject, "AI_INTAKE_FAILED")
        verify(build).prepare(id, "w", subject, request, input)
        verify(build).prepareUpdate(id, "w", subject, request, input)
    }
}
