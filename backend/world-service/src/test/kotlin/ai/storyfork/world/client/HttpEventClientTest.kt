package ai.storyfork.world.client

import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.client.dto.ContentEventResponse
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestTemplate

class HttpEventClientTest {
    private val template = RestTemplate()
    private val server = MockRestServiceServer.createServer(template)
    private val client = HttpEventClient(
        RestClient.builder(template).baseUrl("http://content.test").build(),
    )
    private val request = ContentEventRequest("k", "t", "o", "world", "id")

    @Test fun `save returns body on 202`() {
        server.expect(ExpectedCount.once(), requestTo("http://content.test/internal/v1/world-port/events"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess("""{"id":"${UUID.randomUUID()}","created":true}""", MediaType.APPLICATION_JSON))
        assertTrue(client.save(request).created)
        server.verify()
    }

    @Test fun `4xx is definitive failure`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/events")).andRespond(withRawStatus(422))
        val error = assertThrows(EventSaveFailure::class.java) { client.save(request) }
        assertTrue(error.definitive)
        assertEquals(422, error.status)
    }

    @Test fun `401 is transient service-token failure`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/events")).andRespond(withRawStatus(401))
        val error = assertThrows(EventSaveFailure::class.java) { client.save(request) }
        assertFalse(error.definitive)
        assertEquals(401, error.status)
    }

    @Test fun `403 is transient service-token failure`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/events")).andRespond(withRawStatus(403))
        val error = assertThrows(EventSaveFailure::class.java) { client.save(request) }
        assertFalse(error.definitive)
        assertEquals(403, error.status)
    }

    @Test fun `5xx is transient failure`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/events")).andRespond(withRawStatus(503))
        val error = assertThrows(EventSaveFailure::class.java) { client.save(request) }
        assertFalse(error.definitive)
        assertEquals(503, error.status)
    }
}
