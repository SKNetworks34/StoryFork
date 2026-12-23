package ai.storyfork.world.auth

import ai.storyfork.world.auth.client.CoreAuthClient
import ai.storyfork.world.auth.client.VerifiedMemberResponse
import ai.storyfork.world.auth.config.WorldSecurityConfig
import ai.storyfork.world.auth.service.CoreAuthVerificationService
import java.security.Principal
import java.util.UUID
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.json.JsonMapper

/**
 * 체인 접두사가 겹치지 않는지 토큰별로 고정한다. `/mcp` 체인은 익명 통과·잘못된 Bearer 401·API Key 401을 고정한다(MCP 서버는 올리지 않는다). DB·JPA 없음.
 */
@WebMvcTest(
    controllers = [WorldInternalSecurityChainIntegrationTest.Probe::class],
    properties = [
        "CONTENT_WORLD_SERVICE_TOKEN=content-world-test-token-at-least-32-chars",
        "OPERATIONS_SERVICE_TOKEN=operations-test-token-at-least-32-charsxx",
        "INTERNAL_TOKEN=internal-test-token-at-least-32-characters",
    ],
)
@Import(
    WorldSecurityConfig::class,
    WorldInternalSecurityChainIntegrationTest.Probe::class,
    WorldInternalSecurityChainIntegrationTest.MvcSecurity::class,
    WorldInternalSecurityChainIntegrationTest.Beans::class,
)
class WorldInternalSecurityChainIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    class MvcSecurity

    @TestConfiguration(proxyBeanMethods = false)
    class Beans {
        @Bean fun jsonMapper() = JsonMapper.builder().build()

        @Bean fun coreAuthVerificationService(): CoreAuthVerificationService {
            val client = mock(CoreAuthClient::class.java)
            `when`(client.verify("Bearer good")).thenReturn(VerifiedMemberResponse(MEMBER))
            `when`(client.verify("Bearer sfk_key")).thenReturn(VerifiedMemberResponse(MEMBER, false, "api-key"))
            `when`(client.verify("Bearer bad")).thenThrow(HttpClientErrorException(HttpStatus.UNAUTHORIZED))
            return CoreAuthVerificationService(client)
        }
    }

    @RestController
    class Probe {
        @GetMapping("/internal/v1/content-port/world-studios")
        fun contentPort() = mapOf("ok" to true)

        @PutMapping("/internal/v1/world-studios/{id}/restriction")
        fun opsRestriction() = mapOf("ok" to true)

        @GetMapping("/internal/v1/card-categories")
        fun opsCategories() = mapOf("ok" to true)

        @GetMapping("/internal/v1/ai/manuscript-build/x")
        fun aiCallback() = mapOf("ok" to true)

        @PostMapping("/mcp")
        fun mcp(principal: Principal?) = mapOf("member" to principal?.name)
    }

    @Autowired lateinit var mvc: MockMvc

    private val content = "content-world-test-token-at-least-32-chars"
    private val ops = "operations-test-token-at-least-32-charsxx"
    private val ai = "internal-test-token-at-least-32-characters"

    @Test
    fun `content-port accepts Content token and rejects Operations token`() {
        mvc.perform(get("/internal/v1/content-port/world-studios").header("X-Content-Service-Token", content))
            .andExpect(status().isOk)
        mvc.perform(get("/internal/v1/content-port/world-studios").header("X-Operations-Service-Token", ops))
            .andExpect(status().isForbidden)
        mvc.perform(get("/internal/v1/content-port/world-studios")).andExpect(status().isForbidden)
    }

    @Test
    fun `operations world-studios and card-categories accept Operations token and reject Content token`() {
        mvc.perform(put("/internal/v1/world-studios/00000000-0000-0000-0000-000000000001/restriction").header("X-Operations-Service-Token", ops))
            .andExpect(status().isOk)
        mvc.perform(put("/internal/v1/world-studios/00000000-0000-0000-0000-000000000001/restriction").header("X-Content-Service-Token", content))
            .andExpect(status().isForbidden)
        mvc.perform(get("/internal/v1/card-categories").header("X-Operations-Service-Token", ops))
            .andExpect(status().isOk)
        mvc.perform(get("/internal/v1/card-categories").header("X-Content-Service-Token", content))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `ai callback accepts Internal token and rejects other service tokens`() {
        mvc.perform(get("/internal/v1/ai/manuscript-build/x").header("X-Internal-Token", ai))
            .andExpect(status().isOk)
        mvc.perform(get("/internal/v1/ai/manuscript-build/x").header("X-Content-Service-Token", content))
            .andExpect(status().isForbidden)
        mvc.perform(get("/internal/v1/ai/manuscript-build/x").header("X-Operations-Service-Token", ops))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `mcp lets anonymous calls through and carries the verified member`() {
        mvc.perform(post("/mcp")).andExpect(status().isOk).andExpect(jsonPath("$.member").value(null as String?))
        mvc.perform(post("/mcp").header("Authorization", "Bearer good"))
            .andExpect(status().isOk).andExpect(jsonPath("$.member").value("$MEMBER"))
    }

    @Test
    fun `mcp rejects an invalid bearer and an api key with 401`() {
        mvc.perform(post("/mcp").header("Authorization", "Bearer bad")).andExpect(status().isUnauthorized)
        mvc.perform(post("/mcp").header("Authorization", "Bearer sfk_key"))
            .andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("API_KEY_NOT_ALLOWED"))
    }

    companion object {
        private val MEMBER: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    }
}
