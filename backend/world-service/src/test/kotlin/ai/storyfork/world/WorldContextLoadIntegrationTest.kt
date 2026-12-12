package ai.storyfork.world

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

/**
 * CI: 전체 컨텍스트가 뜨는지와 모호한 핸들러 매핑이 없는지 확인한다.
 * 같은 경로라도 HTTP 메서드·params·headers 조건이 다르면 정상이다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "TEST_WORLDSTUDIO_DATABASE_URL", matches = ".+")
class WorldContextLoadIntegrationTest {
    @Autowired lateinit var mapping: RequestMappingHandlerMapping

    @Test
    fun `context starts and handler mappings are unique`() {
        val infos = mapping.handlerMethods.keys
        assertTrue(infos.isNotEmpty())
        val dupes = infos.groupBy { it }.filterValues { it.size > 1 }.keys
        assertTrue(dupes.isEmpty(), "ambiguous mappings: $dupes")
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
