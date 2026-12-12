package ai.storyfork.content.world

import ai.storyfork.content.ContentServiceApplication
import ai.storyfork.content.attachment.client.AttachmentStorageClient
import ai.storyfork.content.attachment.client.dto.AttachmentObjectPayload
import ai.storyfork.content.attachment.client.dto.AttachmentObjectResult
import ai.storyfork.content.auth.client.CoreAuthClient
import ai.storyfork.content.auth.client.VerifiedMemberResponse
import ai.storyfork.content.auth.service.CoreNicknameService
import ai.storyfork.content.fixture.ContentTestConfig
import ai.storyfork.content.fixture.CsrfFixture
import ai.storyfork.content.worldclient.WorldStudioClient
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Hosted CI only: 카드 첨부 HTTP를 Content에서 확인하고, 카드 존재는 World 포트 대역([WorldStudioClient.hasCard])으로 본다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_ATTACHMENT_DATABASE_URL", matches = ".+")
class CardAttachmentHttpIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class Doubles {
        val objects = ConcurrentHashMap<String, ByteArray>()
        val worlds = mock(WorldStudioClient::class.java)
        @Bean @Primary fun cardAttachmentTestCoreAuthClient(): CoreAuthClient = mock(CoreAuthClient::class.java)
        @Bean @Primary fun cardAttachmentTestCoreNicknames(): CoreNicknameService = mock(CoreNicknameService::class.java)
        @Bean @Primary fun cardAttachmentTestWorldStudio(): WorldStudioClient = worlds
        @Bean @Primary fun cardAttachmentTestStorage(): AttachmentStorageClient {
            val storage = mock(AttachmentStorageClient::class.java)
            doAnswer {
                objects[it.getArgument(0)] = it.getArgument<AttachmentObjectPayload>(1).bytes
                Unit
            }.`when`(storage).upload(anyString(), any(AttachmentObjectPayload::class.java) ?: AttachmentObjectPayload(ByteArray(0), ""))
            `when`(storage.read(anyString())).thenAnswer { AttachmentObjectResult(objects.getValue(it.getArgument(0))) }
            doAnswer { objects.remove(it.getArgument<String>(0)); Unit }.`when`(storage).delete(anyString())
            return storage
        }
    }

    private val png: ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

    @Test fun `only the world owner attaches files to a saved card and a removed card or deleted world hides them`() {
        SpringApplicationBuilder(ContentServiceApplication::class.java, Doubles::class.java, ContentTestConfig::class.java).run(
            "--server.port=0",
            "--DATABASE_URL=${System.getenv("TEST_ATTACHMENT_DATABASE_URL")}",
            "--DATABASE_USER=content_test",
            "--DATABASE_PASSWORD=",
            "--CONTENT_CORE_AUTH_TOKEN=content-test-service-credential-at-least-32",
            "--CONTENT_WORLD_SERVICE_TOKEN=content-world-test-token-at-least-32-chars",
            "--WORLD_SERVICE_BASE_URL=http://127.0.0.1:9",
            "--app.setting-attachments.bucket=card-attachment-test",
            "--app.setting-attachments.region=us-east-1",
            "--app.setting-attachments.endpoint=${System.getenv("TEST_ATTACHMENT_S3_ENDPOINT") ?: "http://127.0.0.1:19087"}",
        ).use { ctx ->
            val client = HttpClient.newHttpClient()
            val mapper = ctx.getBean(JsonMapper::class.java)
            val core = ctx.getBean(CoreAuthClient::class.java)
            val worlds = ctx.getBean(Doubles::class.java).worlds
            val owner = UUID.randomUUID()
            val other = UUID.randomUUID()
            val world = UUID.randomUUID()
            val card = UUID.randomUUID()
            val removed = UUID.randomUUID()
            for (id in listOf(owner, other)) `when`(core.verify("Bearer $id")).thenReturn(VerifiedMemberResponse(id))
            `when`(worlds.hasCard(world, owner, card)).thenReturn(true)
            `when`(worlds.hasCard(world, owner, removed)).thenReturn(false)
            `when`(worlds.hasCard(world, other, card)).thenReturn(false)

            val host = "http://127.0.0.1:${ctx.environment.getProperty("local.server.port")}"
            fun call(path: String, actor: UUID? = owner, method: String = "GET", body: ByteArray? = null, type: String = "application/json"): HttpResponse<ByteArray> {
                val request = HttpRequest.newBuilder(URI.create(host + path))
                if (body != null) request.header("Content-Type", type)
                if (actor != null) request.header("Authorization", "Bearer $actor")
                if (method != "GET") request.header("Cookie", CsrfFixture.cookie).header("X-CSRF-TOKEN", CsrfFixture.token())
                request.method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(body))
                return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray())
            }
            fun upload(path: String, actor: UUID? = owner): HttpResponse<ByteArray> {
                val boundary = "card-attachment-${UUID.randomUUID()}"
                val body = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"note.png\"\r\nContent-Type: image/png\r\n\r\n".toByteArray() +
                    png + "\r\n--$boundary--\r\n".toByteArray()
                return call(path, actor, "POST", body, "multipart/form-data; boundary=$boundary")
            }
            fun json(response: HttpResponse<ByteArray>): JsonNode = mapper.readTree(response.body())

            val base = "/api/v1/world-studios/$world/cards/$card/attachments"
            assertEquals(201, upload(base).statusCode())
            assertEquals(1, json(call(base)).path("attachments").size())
            assertEquals(404, upload(base, other).statusCode())
            assertEquals(404, upload("/api/v1/world-studios/$world/cards/$removed/attachments").statusCode())
            assertTrue(ctx.getBean(Doubles::class.java).objects.isNotEmpty())
        }
    }
}
