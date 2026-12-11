package ai.storyfork.world.client

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.dto.EpisodeListResponse
import ai.storyfork.world.client.dto.PublishedEpisodeListResponse
import ai.storyfork.world.client.dto.WorkAccessResult
import ai.storyfork.world.client.dto.WorkWorldLinkResponse
import java.net.SocketTimeoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestTemplate
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

class HttpContentPortClientTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private val template = RestTemplate()
    private val server = MockRestServiceServer.createServer(template)
    private val rest = RestClient.builder(template).baseUrl("http://content.test").build()
    private val access = HttpWorkAccessClient(rest)

    @Test fun `EpisodeListResponse round-trips JSON array`() {
        val json = """[{"number":1,"draft":{"title":"t","body":"b","revision":0},"versions":[],"publishedVersionId":null,"inherited":false,"updatedAt":null}]"""
        val read = mapper.readValue(json, EpisodeListResponse::class.java)
        assertEquals(1, read.items.single().number)
        assertTrue(mapper.writeValueAsString(read).startsWith("["))
        assertEquals(1, mapper.readValue(mapper.writeValueAsString(read), EpisodeListResponse::class.java).items.single().number)
    }

    @Test fun `PublishedEpisodeListResponse round-trips empty and filled arrays`() {
        assertTrue(mapper.readValue("[]", PublishedEpisodeListResponse::class.java).items.isEmpty())
        val json = """[{"number":1,"version":1,"versionId":"v1","title":"t","body":"b"}]"""
        val read = mapper.readValue(json, PublishedEpisodeListResponse::class.java)
        assertEquals("v1", read.items.single().versionId)
        assertTrue(mapper.writeValueAsString(read).startsWith("["))
    }

    @Test fun `list deserializes Content array response`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/works/w/episodes?owner=o&summary=false"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""[{"number":1,"draft":{"title":"t","body":"","revision":1},"versions":[],"publishedVersionId":null,"inherited":false,"updatedAt":null}]""", MediaType.APPLICATION_JSON))
        assertEquals(1, access.list("w", "o", false).items.single().number)
        server.verify()
    }

    @Test fun `publishedEpisodes deserializes Content array response`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/works/w/published-episodes"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""[{"number":1,"version":1,"versionId":"v","title":"t","body":"b"}]""", MediaType.APPLICATION_JSON))
        assertEquals("v", access.publishedEpisodes("w").items.single().versionId)
        server.verify()
    }

    @Test fun `WorkAccessResult and WorkWorldLinkResponse object round-trips`() {
        val accessJson = """{"id":"w","ownerId":"o","title":"t","summary":"","revision":1,"worldId":"wid","visibility":"private","allowFork":true,"allowForkPublication":true,"source":null}"""
        assertEquals("w", mapper.readValue(accessJson, WorkAccessResult::class.java).id)
        val linkJson = """{"workId":"w","worldId":null}"""
        assertEquals("w", mapper.readValue(linkJson, WorkWorldLinkResponse::class.java).workId)
    }

    @Test fun `access maps 401 to 502`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/works/w/access")).andRespond(withRawStatus(401))
        assertEquals(502, assertThrows(ContentFailure::class.java) { access.get("w") }.status)
        server.verify()
    }

    @Test fun `access maps 403 to 502`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/works/w/access")).andRespond(withRawStatus(403))
        assertEquals(502, assertThrows(ContentFailure::class.java) { access.get("w") }.status)
        server.verify()
    }

    @Test fun `access keeps 404`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/works/w/access")).andRespond(withRawStatus(404))
        assertEquals(404, assertThrows(ContentFailure::class.java) { access.get("w") }.status)
        server.verify()
    }

    @Test fun `access keeps 422`() {
        server.expect(requestTo("http://content.test/internal/v1/world-port/works/w/access")).andRespond(withRawStatus(422))
        assertEquals(422, assertThrows(ContentFailure::class.java) { access.get("w") }.status)
        server.verify()
    }

    @Test fun `mapStatus remaps service-token failures`() {
        val error = assertThrows(ContentFailure::class.java) { mapStatus(401, """{"detail":"no"}""") }
        assertEquals(502, error.status)
        assertEquals(409, assertThrows(ContentFailure::class.java) { mapStatus(409, "충돌") }.status)
    }

    @Test fun `ResourceAccessException helper is 502`() {
        assertEquals(502, assertThrows(ContentFailure::class.java) {
            throw contentPortFailure(ResourceAccessException("timeout", SocketTimeoutException()))
        }.status)
    }
}
