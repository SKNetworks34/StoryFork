package ai.storyfork.world

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * CI: 전체 컨텍스트가 뜨는지와 모호한 핸들러 매핑이 없는지 확인한다.
 * 같은 경로라도 HTTP 메서드·params·headers 조건이 다르면 정상이다.
 * 같은 컨텍스트에서 `/mcp`가 실제 HTTP로 세계관 도구 18개를 내놓는지도 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "TEST_WORLDSTUDIO_DATABASE_URL", matches = ".+")
class WorldContextLoadIntegrationTest {
    @Autowired lateinit var mapping: RequestMappingHandlerMapping
    @Autowired lateinit var json: JsonMapper
    @LocalServerPort var port = 0

    @Test
    fun `context starts and handler mappings are unique`() {
        val infos = mapping.handlerMethods.keys
        assertTrue(infos.isNotEmpty())
        val dupes = infos.groupBy { it }.filterValues { it.size > 1 }.keys
        assertTrue(dupes.isEmpty(), "ambiguous mappings: $dupes")
    }

    @Test
    fun `mcp lists the eighteen world tools and a user tool without a token is a 401 tool error`() {
        val names = rpc("tools/list", "{}").path("tools").values().map { it.path("name").asString() }

        assertEquals(setOf("world_studio_list", "world_studio_create", "world_studio_read", "world_studio_edit_draft", "world_studio_save_revision",
            "world_studio_update_publication", "world_studio_revisions", "world_studio_revision_read", "world_studio_public_list",
            "world_studio_public_card_search", "world_studio_public_read", "world_analysis_create", "world_analysis_list", "world_analysis_read",
            "world_analysis_candidates", "world_analysis_decide", "world_analysis_apply", "world_analysis_application_read"), names.toSet())

        val result = rpc("tools/call", """{"name":"world_studio_list","arguments":{}}""")

        assertTrue(result.path("isError").asBoolean(false), result.toString())
        assertEquals("HTTP 401 AUTHENTICATION_REQUIRED", result.path("content").path(0).path("text").asString().lines().first())
    }

    /** 토큰·CSRF·쿠키 없이 보내는 MCP 요청이다. HTTP 200의 `result`를 돌려준다. */
    private fun rpc(method: String, params: String): JsonNode {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/mcp"))
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""))
        val response = HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode(), response.body())
        return json.readTree(response.body()).path("result")
    }

    companion object {
        @JvmStatic private var fixture: WorldStudioPostgresFixture? = null
        @JvmStatic private var content: ContentWorldPortFixture? = null

        @JvmStatic
        @AfterAll
        fun closeDb() {
            fixture?.close()
            fixture = null
            content?.close()
            content = null
        }

        @JvmStatic
        @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            val db = fixture ?: WorldStudioPostgresFixture("independent").also {
                it.studio().migrate()
                fixture = it
            }
            val port = content ?: ContentWorldPortFixture().also { content = it }
            registry.add("DATABASE_URL") { db.url }
            registry.add("DATABASE_USER") { System.getenv("TEST_WORLDSTUDIO_DATABASE_USER") }
            registry.add("DATABASE_PASSWORD") { System.getenv("TEST_WORLDSTUDIO_DATABASE_PASSWORD") }
            registry.add("NEO4J_URI") { System.getenv("NEO4J_URI") ?: "bolt://127.0.0.1:7687" }
            registry.add("NEO4J_PASSWORD") { System.getenv("NEO4J_PASSWORD") ?: "" }
            registry.add("WORLD_SERVICE_TOKEN") { "world-service-test-token-at-least-32-chars" }
            registry.add("CONTENT_WORLD_SERVICE_TOKEN") { "content-world-test-token-at-least-32" }
            registry.add("OPERATIONS_SERVICE_TOKEN") { "operations-test-token-at-least-32-charsxx" }
            registry.add("INTERNAL_TOKEN") { "internal-test-token-at-least-32-characters" }
            registry.add("CONTENT_SERVICE_BASE_URL") { port.baseUrl }
            registry.add("spring.flyway.enabled") { "false" }
            registry.add("app.worldstudio.seeders-enabled") { "false" }
        }
    }
}
