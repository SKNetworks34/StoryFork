package ai.storyfork.content.worldclient

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.world.service.dto.PublicWorldSearchEntry
import ai.storyfork.content.world.service.dto.WorldStudioSummaryResponse
import java.net.SocketTimeoutException
import java.util.UUID
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.util.DefaultUriBuilderFactory
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

/** MockRestServiceServer만 쓴다(Spring 컨텍스트·소켓 없음). CI 규칙은 MockRestServiceServer를 integrationTest로 둔다. */
class HttpWorldPortClientTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private lateinit var server: MockRestServiceServer
    private lateinit var studio: HttpWorldStudioClient
    private lateinit var publicWorlds: HttpPublicWorldClient
    private lateinit var builds: HttpManuscriptBuildClient

    @BeforeEach
    fun setUp() {
        // production RestClient(Boot)와 같이 TEMPLATE_AND_VALUES로 쿼리 값을 인코딩한다.
        val factory = DefaultUriBuilderFactory("http://world.test").also {
            it.encodingMode = DefaultUriBuilderFactory.EncodingMode.TEMPLATE_AND_VALUES
        }
        val builder = RestClient.builder().uriBuilderFactory(factory).baseUrl("http://world.test")
        server = MockRestServiceServer.bindTo(builder).build()
        val rest = builder.build()
        studio = HttpWorldStudioClient(rest, rest)
        publicWorlds = HttpPublicWorldClient(rest, rest)
        builds = HttpManuscriptBuildClient(rest)
    }

    @Test fun `WorldStudioSummary list deserializes array response`() {
        val id = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val subject = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val json = """[{"worldId":"$id","name":"n","description":"","draftRevision":1,"relationshipStatus":"current","visibility":"private","genre":null,"hasCover":false,"linkedWorkId":null,"cardCount":0}]"""
        server.expect(requestTo("http://world.test/internal/v1/content-port/world-studios?subject=$subject"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(json, MediaType.APPLICATION_JSON))
        assertEquals(id, studio.list(subject).single().worldId)
        assertTrue(mapper.writeValueAsString(mapper.readValue(json, Array<WorldStudioSummaryResponse>::class.java)).startsWith("["))
        server.verify()
    }

    @Test fun `searchEntries deserializes array response`() {
        val id = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val card = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val json = """[{"worldId":"$id","name":"w","description":"","author":"a","cards":[{"cardId":"$card","title":"t","aliases":[],"tags":[]}]}]"""
        server.expect(requestTo("http://world.test/internal/v1/content-port/public-worlds/search-entries"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(json, MediaType.APPLICATION_JSON))
        val entry = publicWorlds.searchEntries().single()
        assertEquals(id, entry.worldId)
        assertEquals("t", entry.cards.single().title)
        assertEquals(
            entry.cards.single().cardId,
            mapper.readValue(json, Array<PublicWorldSearchEntry>::class.java).single().cards.single().cardId,
        )
        server.verify()
    }

    @Test fun `hiddenCardTitles deserializes string array`() {
        val id = UUID.fromString("55555555-5555-5555-5555-555555555555")
        server.expect(requestTo("http://world.test/internal/v1/content-port/world-studios/$id/hidden-card-titles?upto=3"))
            .andRespond(withSuccess("""["a","b"]""", MediaType.APPLICATION_JSON))
        assertEquals(listOf("a", "b"), publicWorlds.hiddenCardTitles(id, 3))
        server.verify()
    }

    @Test fun `matches reads wrapped boolean`() {
        val owner = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val world = UUID.fromString("77777777-7777-7777-7777-777777777777")
        server.expect(requestTo("http://world.test/internal/v1/content-port/manuscript-build/job/matches?owner=$owner"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess("""{"matches":true}""", MediaType.APPLICATION_JSON))
        assertTrue(builds.matches("job", owner, ai.storyfork.content.world.service.dto.ManuscriptBuildRequest(world, "k", true)))
        server.verify()
    }

    @Test fun `ownerSubject maps 404 to null`() {
        val id = UUID.fromString("88888888-8888-8888-8888-888888888888")
        server.expect(requestTo("http://world.test/internal/v1/content-port/world-studios/$id/owner-subject"))
            .andRespond(withRawStatus(404))
        assertNull(studio.ownerSubject(id))
        server.verify()
    }

    @Test fun `maps 401 and 403 to 502`() {
        val id = UUID.fromString("99999999-9999-9999-9999-999999999999")
        server.expect(requestTo("http://world.test/internal/v1/content-port/world-studios/$id/owner-subject")).andRespond(withRawStatus(401))
        server.expect(requestTo("http://world.test/internal/v1/content-port/genre-world-counts")).andRespond(withRawStatus(403))
        assertEquals(502, assertThrows(ContentFailure::class.java) { studio.ownerSubject(id) }.status)
        assertEquals(502, assertThrows(ContentFailure::class.java) { studio.worldCounts() }.status)
        server.verify()
    }

    @Test fun `keeps 409 code and detail from WorldStudio body`() {
        val subject = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        server.expect(requestTo("http://world.test/internal/v1/content-port/world-studios?subject=$subject"))
            .andRespond(withRawStatus(409).body("""{"code":"WORLD_LINKED","detail":"연결됨"}""").contentType(MediaType.APPLICATION_JSON))
        val error = assertThrows(ContentFailure::class.java) { studio.list(subject) }
        assertEquals(409, error.status)
        assertEquals("WORLD_LINKED", error.code)
        assertEquals("연결됨", error.message)
        server.verify()
    }

    @Test fun `list and cards encode braces plus and hangul search queries as variables`() {
        val pageJson = """{"items":[],"page":0,"size":24,"total":0}"""
        val cardJson = """{"items":[],"page":0,"size":24,"total":0}"""
        // MockRestRequestMatchers는 인코딩된 쿼리 문자열과 비교한다(Spring 7.0.8).
        val encoded = listOf(
            "{name}" to "%7Bname%7D",
            "A+B" to "A%2BB",
            "한글" to "%ED%95%9C%EA%B8%80",
        )
        // 요청 전에 기대를 모두 쌓는다(호출 뒤 expect 추가 불가).
        for ((_, expected) in encoded) {
            server.expect(requestTo(startsWith("http://world.test/internal/v1/content-port/public-worlds?")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(queryParam("q", expected))
                .andExpect(queryParam("withRelations", "false"))
                .andRespond(withSuccess(pageJson, MediaType.APPLICATION_JSON))
            server.expect(requestTo(startsWith("http://world.test/internal/v1/content-port/public-worlds/cards?")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(queryParam("q", expected))
                .andRespond(withSuccess(cardJson, MediaType.APPLICATION_JSON))
        }
        for ((q, _) in encoded) {
            assertEquals(0, publicWorlds.list(null, q, null, null, false).total)
            assertEquals(0, publicWorlds.cards(q, null, null).total)
        }
        server.verify()
    }

    @Test fun `prepSnapshot reads done failedEpisodes and failureCode`() {
        val owner = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val json = """{"versions":[{"number":1,"versionId":"v1"},{"number":2}],"status":"failed","expiredLease":false,"done":1,"failedEpisodes":[2],"failureCode":"MODEL_TIMEOUT"}"""
        server.expect(requestTo("http://world.test/internal/v1/content-port/manuscript-build/job/prep-snapshot?work=work&owner=$owner"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(json, MediaType.APPLICATION_JSON))
        val snap = builds.prepSnapshot("job", "work", owner.toString())!!
        assertEquals("failed", snap.status)
        assertEquals(1, snap.done)
        assertEquals(listOf(2), snap.failedEpisodes)
        assertEquals("MODEL_TIMEOUT", snap.failureCode)
        assertEquals(listOf(ai.storyfork.content.world.service.ManuscriptBuildVersion(1, "v1"),
            ai.storyfork.content.world.service.ManuscriptBuildVersion(2, null)), snap.versions)
        server.verify()
    }

    @Test fun `ResourceAccessException is 502`() {
        assertEquals(502, assertThrows(ContentFailure::class.java) {
            worldPortFailure(ResourceAccessException("timeout", SocketTimeoutException()))
        }.status)
    }

    @Test fun `mapWorldStatus remaps service-token failures`() {
        assertEquals(502, assertThrows(ContentFailure::class.java) { mapWorldStatus(401, null) }.status)
        assertEquals(404, assertThrows(ContentFailure::class.java) { mapWorldStatus(404, """{"code":"WORLD_NOT_FOUND","detail":"없음"}""") }.status)
    }
}
