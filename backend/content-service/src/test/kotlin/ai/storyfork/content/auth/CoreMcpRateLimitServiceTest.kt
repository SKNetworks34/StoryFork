package ai.storyfork.content.auth

import ai.storyfork.content.auth.client.CoreMcpRateLimitClient
import ai.storyfork.content.auth.client.McpRateLimitAcquirePayload
import ai.storyfork.content.auth.client.McpRateLimitAcquireResponse
import ai.storyfork.content.auth.service.CoreMcpRateLimitService
import ai.storyfork.content.mcp.McpToolFailure
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatusCode
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import tools.jackson.databind.json.JsonMapper

/** Core MCP 한도 acquire: 429→재시도 초, 연결·시간 초과·5xx→503. */
class CoreMcpRateLimitServiceTest {
    private val client = mock(CoreMcpRateLimitClient::class.java)
    private val service = CoreMcpRateLimitService(client, JsonMapper.builder().build())
    private val member = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val payload = McpRateLimitAcquirePayload(member)

    @Test
    fun `429 body retryAfterSeconds becomes MCP_RATE_LIMITED tool error`() {
        val body = """{"code":"MCP_RATE_LIMITED","retryAfterSeconds":42}"""
        `when`(client.acquire(payload)).thenThrow(
            HttpClientErrorException.create(HttpStatusCode.valueOf(429), "Too Many", HttpHeaders.EMPTY, body.toByteArray(), Charsets.UTF_8),
        )
        val error = assertThrows(McpToolFailure::class.java) { service.acquire(member) }
        assertEquals(429, error.status)
        assertEquals("MCP_RATE_LIMITED", error.code)
        assertEquals(true, error.cause?.message?.contains("42초") == true)
    }

    @Test
    fun `connection timeout and 5xx become 503 CORE_MCP_RATE_UNAVAILABLE`() {
        `when`(client.acquire(payload))
            .thenThrow(ResourceAccessException("down", IOException("refused")))
            .thenThrow(ResourceAccessException("slow", SocketTimeoutException("read")))
            .thenThrow(HttpServerErrorException.create(HttpStatusCode.valueOf(500), "x", HttpHeaders.EMPTY, ByteArray(0), Charsets.UTF_8))
            .thenThrow(HttpServerErrorException.create(HttpStatusCode.valueOf(503), "x", HttpHeaders.EMPTY, ByteArray(0), Charsets.UTF_8))

        repeat(4) {
            val error = assertThrows(McpToolFailure::class.java) { service.acquire(member) }
            assertEquals(503, error.status)
            assertEquals("CORE_MCP_RATE_UNAVAILABLE", error.code)
        }
    }

    @Test
    fun `allowed response succeeds`() {
        `when`(client.acquire(payload)).thenReturn(McpRateLimitAcquireResponse(allowed = true))
        service.acquire(member)
    }
}
