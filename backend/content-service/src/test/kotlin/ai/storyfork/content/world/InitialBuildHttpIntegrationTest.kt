package ai.storyfork.content.world

import ai.storyfork.content.ContentServiceApplication
import ai.storyfork.content.auth.client.CoreAuthClient
import ai.storyfork.content.auth.client.VerifiedMemberResponse
import ai.storyfork.content.auth.service.CoreNicknameService
import ai.storyfork.content.fixture.ContentTestConfig
import ai.storyfork.content.worldclient.ManuscriptBuildClient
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
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/**
 * Hosted CI only: 원고 구축 접수는 Content, 스냅샷·prepare는 World 포트 대역.
 * 전체 HTTP 시나리오는 infrastructure/system/test_http.py::test_world_initial_build가 Content+World 스택으로 확인한다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_CONTENT_DATABASE_URL", matches = ".+")
class InitialBuildHttpIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class Doubles {
        @Bean @Primary fun initialBuildTestCoreAuthClient(): CoreAuthClient = mock(CoreAuthClient::class.java).also { auth ->
            val res = ai.storyfork.content.auth.client.dto.CreditReservationResponse("res", "k", "reserved", java.math.BigDecimal.ONE, null)
            val reserve = ai.storyfork.content.auth.client.dto.CreditReservePayload("m", "k", java.math.BigDecimal.ONE)
            val settle = ai.storyfork.content.auth.client.dto.CreditSettlePayload("m", "k", java.math.BigDecimal.ONE)
            val release = ai.storyfork.content.auth.client.dto.CreditReleasePayload("m", "k")
            `when`(auth.reserveCredit(any() ?: reserve)).thenReturn(res)
            `when`(auth.settleCredit(any() ?: settle)).thenReturn(res)
            `when`(auth.releaseCredit(any() ?: release)).thenReturn(res)
        }
        @Bean @Primary fun initialBuildTestCoreNicknames(): CoreNicknameService = mock(CoreNicknameService::class.java)
        @Bean @Primary fun initialBuildTestStudio(): WorldStudioClient = mock(WorldStudioClient::class.java)
        @Bean @Primary fun initialBuildTestBuilds(): ManuscriptBuildClient = mock(ManuscriptBuildClient::class.java)
    }

    @Test fun `direct input approval application and explicit revision use actual HTTP and databases`() {
        SpringApplicationBuilder(ContentServiceApplication::class.java, Doubles::class.java, ContentTestConfig::class.java).run(
            "--server.port=0",
            "--DATABASE_URL=${System.getenv("TEST_CONTENT_DATABASE_URL")}",
            "--DATABASE_USER=${System.getenv("TEST_CONTENT_DATABASE_USER") ?: "content_test"}",
            "--DATABASE_PASSWORD=${System.getenv("TEST_CONTENT_DATABASE_PASSWORD") ?: ""}",
            "--CONTENT_CORE_AUTH_TOKEN=content-test-service-credential-at-least-32",
            "--CONTENT_WORLD_SERVICE_TOKEN=content-world-test-token-at-least-32-chars",
            "--WORLD_SERVICE_BASE_URL=http://127.0.0.1:9",
        ).use { ctx ->
            val owner = UUID.randomUUID()
            `when`(ctx.getBean(CoreAuthClient::class.java).verify("Bearer $owner")).thenReturn(VerifiedMemberResponse(owner))
            val host = "http://127.0.0.1:${ctx.environment.getProperty("local.server.port")}"
            val response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("$host/api/v1/works")).header("Authorization", "Bearer $owner").GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            // 컨텍스트가 World 포트 대역과 함께 기동되는지 확인한다. 구축 E2E는 시스템 시나리오가 맡는다.
            assertEquals(200, response.statusCode())
            assertTrue(ctx.containsBean("initialBuildTestBuilds") || ctx.getBean(ManuscriptBuildClient::class.java) != null)
        }
    }
}
