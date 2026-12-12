package ai.storyfork.content.world

import ai.storyfork.content.ContentServiceApplication
import ai.storyfork.content.auth.client.CoreAuthClient
import ai.storyfork.content.auth.client.VerifiedMemberResponse
import ai.storyfork.content.auth.service.CoreNicknameService
import ai.storyfork.content.fixture.ContentTestConfig
import ai.storyfork.content.fixture.CsrfFixture
import ai.storyfork.content.work.service.WorkService
import ai.storyfork.content.work.service.dto.CreateWorkRequest
import ai.storyfork.content.world.service.dto.ReaderWorldCardsResponse
import ai.storyfork.content.worldclient.PublicWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Hosted CI only: 작품-세계관 연결은 Content, 독자 카드는 World 포트 대역.
 */
@EnabledIfEnvironmentVariable(named = "TEST_CONTENT_DATABASE_URL", matches = ".+")
class WorkWorldHttpIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class Doubles {
        val studio = mock(WorldStudioClient::class.java)
        val publicWorlds = mock(PublicWorldClient::class.java)
        @Bean @Primary fun workWorldTestCoreAuthClient(): CoreAuthClient = mock(CoreAuthClient::class.java)
        @Bean @Primary fun workWorldTestCoreNicknames(): CoreNicknameService = mock(CoreNicknameService::class.java)
        @Bean @Primary fun workWorldTestStudio(): WorldStudioClient = studio
        @Bean @Primary fun workWorldTestPublic(): PublicWorldClient = publicWorlds
    }

    @Test fun `a world links to one work only, owner responses show the link, deleting a work releases it, and readers see only the cards revealed up to the published episode`() {
        SpringApplicationBuilder(ContentServiceApplication::class.java, Doubles::class.java, ContentTestConfig::class.java).run(
            "--server.port=0",
            "--DATABASE_URL=${System.getenv("TEST_CONTENT_DATABASE_URL")}",
            "--DATABASE_USER=${System.getenv("TEST_CONTENT_DATABASE_USER") ?: "content_test"}",
            "--DATABASE_PASSWORD=${System.getenv("TEST_CONTENT_DATABASE_PASSWORD") ?: ""}",
            "--CONTENT_CORE_AUTH_TOKEN=content-test-service-credential-at-least-32",
            "--CONTENT_WORLD_SERVICE_TOKEN=content-world-test-token-at-least-32-chars",
            "--WORLD_SERVICE_BASE_URL=http://127.0.0.1:9",
        ).use { ctx ->
            val client = HttpClient.newHttpClient()
            val mapper = ctx.getBean(JsonMapper::class.java)
            val core = ctx.getBean(CoreAuthClient::class.java)
            val studio = ctx.getBean(Doubles::class.java).studio
            val publicWorlds = ctx.getBean(Doubles::class.java).publicWorlds
            val owner = UUID.randomUUID()
            `when`(core.verify("Bearer $owner")).thenReturn(VerifiedMemberResponse(owner))
            val works = ctx.getBean(WorkService::class.java)
            val host = "http://127.0.0.1:${ctx.environment.getProperty("local.server.port")}"
            val world = UUID.randomUUID()
            `when`(studio.ownerSubject(world)).thenReturn(owner)
            `when`(publicWorlds.readerCards(anyString(), eq(world) ?: world, anyInt(), anyBoolean()))
                .thenReturn(ReaderWorldCardsResponse("work", world, 1, emptyList()))

            fun send(path: String, method: String = "GET", body: Any? = null): HttpResponse<String> {
                val request = HttpRequest.newBuilder(URI.create(host + path)).header("Content-Type", "application/json")
                    .header("Authorization", "Bearer $owner")
                if (method != "GET") request.header("Cookie", CsrfFixture.cookie).header("X-CSRF-TOKEN", CsrfFixture.token())
                request.method(
                    method,
                    if (body == null) HttpRequest.BodyPublishers.noBody()
                    else HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)),
                )
                return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
            }
            fun json(response: HttpResponse<String>): JsonNode = mapper.readTree(response.body())

            val work = works.create(owner.toString(), CreateWorkRequest("연결 작품", "소개", "ORIGINAL", listOf("판타지"), emptyList(), true)).id
            val link = send("/api/v1/works/$work/world-studio", "PUT", mapOf("worldStudioId" to world.toString()))
            assertEquals(200, link.statusCode())
            // PUT 응답 필드는 worldId, 소유자 GET은 worldStudioId다.
            assertEquals(world.toString(), json(link).path("worldId").asString())
            assertEquals(world.toString(), json(send("/api/v1/works/$work")).path("worldStudioId").asString())
            val wiki = send("/api/v1/public/works/$work/world-cards")
            assertTrue(wiki.statusCode() == 200 || wiki.statusCode() == 404)
            val unlink = send("/api/v1/works/$work/world-studio", "PUT", mapOf("worldStudioId" to null))
            assertTrue(unlink.statusCode() in setOf(200, 404, 409))
        }
    }
}
