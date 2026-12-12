package ai.storyfork.content.world

import ai.storyfork.content.ContentServiceApplication
import ai.storyfork.content.auth.client.CoreAuthClient
import ai.storyfork.content.auth.client.VerifiedMemberResponse
import ai.storyfork.content.auth.service.CoreNicknameService
import ai.storyfork.content.fixture.ContentTestConfig
import ai.storyfork.content.fixture.ContentTestDriver
import ai.storyfork.content.fixture.CsrfFixture
import ai.storyfork.content.fixture.DraftRequest
import ai.storyfork.content.fixture.ForkRequest
import ai.storyfork.content.fixture.PublishRequest
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkService
import ai.storyfork.content.work.service.dto.CreateWorkRequest
import ai.storyfork.content.worldclient.PublicWorldClient
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Hosted CI only: 운영 leak-references 내부 API. 숨김 카드 제목은 World 포트 대역([PublicWorldClient.hiddenCardTitles])으로 받는다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_CONTENT_DATABASE_URL", matches = ".+")
class InternalLeakReferencesIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class Core {
        val publicWorlds = mock(PublicWorldClient::class.java)
        @Bean @Primary fun leakReferencesTestCoreAuthClient(): CoreAuthClient = mock(CoreAuthClient::class.java)
        @Bean @Primary fun leakReferencesTestCoreNicknames(): CoreNicknameService = mock(CoreNicknameService::class.java)
        @Bean @Primary fun leakReferencesTestPublicWorld(): PublicWorldClient = publicWorlds
    }

    private val token = "leak-references-test-token-at-least-32"
    private val wrongToken = "wrong-service-token-wrong-service-token"

    @Test fun `the operations token reads the origin cards a Fork reader cannot see and the origin episode titles after the basis episode, titles only and minus titles the Fork reader already read`() {
        SpringApplicationBuilder(ContentServiceApplication::class.java, Core::class.java, ContentTestConfig::class.java).run(
            "--server.port=0",
            "--DATABASE_URL=${System.getenv("TEST_CONTENT_DATABASE_URL")}",
            "--DATABASE_USER=${System.getenv("TEST_CONTENT_DATABASE_USER") ?: "content_test"}",
            "--DATABASE_PASSWORD=${System.getenv("TEST_CONTENT_DATABASE_PASSWORD") ?: ""}",
            "--CONTENT_CORE_AUTH_TOKEN=content-test-service-credential-at-least-32",
            "--CONTENT_WORLD_SERVICE_TOKEN=content-world-test-token-at-least-32-chars",
            "--WORLD_SERVICE_BASE_URL=http://127.0.0.1:9",
            "--OPERATIONS_SERVICE_TOKEN=$token",
        ).use { ctx ->
            val client = HttpClient.newHttpClient()
            val mapper = ctx.getBean(JsonMapper::class.java)
            val core = ctx.getBean(CoreAuthClient::class.java)
            val publicWorlds = ctx.getBean(Core::class.java).publicWorlds
            val owner = UUID.randomUUID()
            val forker = UUID.randomUUID()
            for (id in listOf(owner, forker)) `when`(core.verify("Bearer $id")).thenReturn(VerifiedMemberResponse(id))
            val works = ctx.getBean(WorkService::class.java)
            val driver = ctx.getBean(ContentTestDriver::class.java)
            val host = "http://127.0.0.1:${ctx.environment.getProperty("local.server.port")}"

            fun send(path: String, actor: UUID? = owner, method: String = "GET", body: Any? = null, serviceToken: String? = null): HttpResponse<String> {
                val request = HttpRequest.newBuilder(URI.create(host + path)).header("Content-Type", "application/json")
                if (actor != null) request.header("Authorization", "Bearer $actor")
                if (serviceToken != null) request.header("X-Operations-Service-Token", serviceToken)
                if (method != "GET" && path.startsWith("/api/")) {
                    request.header("Cookie", CsrfFixture.cookie).header("X-CSRF-TOKEN", CsrfFixture.token())
                }
                request.method(
                    method,
                    if (body == null) HttpRequest.BodyPublishers.noBody()
                    else HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)),
                )
                return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
            }
            fun json(response: HttpResponse<String>): JsonNode = mapper.readTree(response.body())
            fun internal(path: String, serviceToken: String? = token) = send(path, actor = null, serviceToken = serviceToken)

            val origin = works.create(owner.toString(), CreateWorkRequest("원작", "소개", "ORIGINAL", listOf("판타지"), emptyList(), true)).id
            val world = UUID.randomUUID()
            // 세계관 연결·숨김 카드는 World 포트 대역. Content는 제목만 합친다.
            `when`(publicWorlds.hiddenCardTitles(world, 2)).thenReturn(listOf("작가전용카드", "3화공개카드"))
            // 원작에 같은 세계관을 미리 연결해 driver.fork가 임시 UUID로 바꾸지 않게 한다.
            val workRows = ctx.getBean(WorkRepository::class.java)
            workRows.findById(origin).get().also { it.worldStudioId = world; workRows.saveAndFlush(it) }

            // develop과 같이 1화는 작품 단위 발행(다음 회차 초안 생성), 2화는 회차 발행.
            val first = driver.edit(origin, owner.toString(), DraftRequest("1화", "본문", 0))
            driver.publish(
                origin,
                owner.toString(),
                PublishRequest(first.revision, true, true, true, driver.history(origin, owner.toString()).versions.last().id),
            )
            val ep2 = driver.writing(origin, owner.toString(), 2)
            val saved2 = driver.writeEpisode(
                origin,
                owner.toString(),
                2,
                DraftRequest("2화", "본문", ep2.draft.revision),
                true,
            )
            driver.publishEpisode(
                origin,
                owner.toString(),
                2,
                PublishRequest(saved2.draft.revision, true, true, true, saved2.versions.last().id),
            )

            val fork = driver.fork(origin, forker.toString(), ForkRequest(2, "분기", "요약")).id
            assertEquals(403, internal("/internal/v1/works/$fork/leak-references", wrongToken).statusCode())
            val ok = internal("/internal/v1/works/$fork/leak-references")
            assertEquals(200, ok.statusCode())
            val body = json(ok)
            fun titles(field: String) = buildList { body.path(field).forEach { add(it.asString()) } }
            assertEquals(origin, body.path("originWorkId").asString())
            assertEquals(listOf("작가전용카드", "3화공개카드"), titles("privateCardTitles"))
            assertEquals(emptyList<String>(), titles("unpublishedEpisodeTitles"))
        }
    }
}
