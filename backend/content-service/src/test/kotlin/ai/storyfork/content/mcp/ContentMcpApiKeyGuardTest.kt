package ai.storyfork.content.mcp

import ai.storyfork.content.auth.service.CoreMcpRateLimitService
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.spec.McpSchema
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

/** API Key 금지 도구·속도 한도·세션 호출은 acquire 안 함. */
class ContentMcpApiKeyGuardTest {
    private val rateLimits = mock(CoreMcpRateLimitService::class.java)
    private val memberId = UUID.randomUUID().toString()

    private fun ctx(apiKey: Boolean): McpTransportContext =
        McpTransportContext.create(mapOf("storyfork.mcp.caller" to McpCaller(memberId, false, apiKey)))

    @Test
    fun `api key forbidden tool is 403 API_KEY_TOOL_FORBIDDEN`() {
        val error = assertThrows(McpToolFailure::class.java) {
            guardApiKeyToolCall(ctx(apiKey = true), "work_delete", rateLimits)
        }
        assertEquals(403, error.status)
        assertEquals("API_KEY_TOOL_FORBIDDEN", error.code)
        verify(rateLimits, never()).acquire(UUID.fromString(memberId))
    }

    @Test
    fun `api key allowed tool acquires rate limit`() {
        guardApiKeyToolCall(ctx(apiKey = true), "work_list_mine", rateLimits)
        verify(rateLimits).acquire(UUID.fromString(memberId))
    }

    @Test
    fun `session caller does not acquire rate limit`() {
        guardApiKeyToolCall(ctx(apiKey = false), "work_delete", rateLimits)
        verify(rateLimits, never()).acquire(UUID.fromString(memberId))
    }

    @Test
    fun `rate limit failure becomes 429 MCP_RATE_LIMITED tool error`() {
        `when`(rateLimits.acquire(UUID.fromString(memberId)))
            .thenThrow(McpToolFailure(429, "MCP_RATE_LIMITED", "한도"))
        val error = assertThrows(McpToolFailure::class.java) {
            guardApiKeyToolCall(ctx(apiKey = true), "work_list_mine", rateLimits)
        }
        assertEquals(429, error.status)
        assertEquals("MCP_RATE_LIMITED", error.code)
    }

    @Test
    fun `forbidden tool set covers delete publish visibility unlink policy and save revision`() {
        assertTrue("work_delete" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("episode_publish" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("episode_update_visibility" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("world_studio_update_publication" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("work_link_world_studio" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("story_plan_delete" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("work_update_policy" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("world_studio_save_revision" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("work_setting_commit" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("work_setting_revert" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("work_notice_create" in API_KEY_FORBIDDEN_TOOLS)
        assertTrue("work_notice_update" in API_KEY_FORBIDDEN_TOOLS)
        assertFalse("world_studio_edit_draft" in API_KEY_FORBIDDEN_TOOLS)
        assertFalse("work_update" in API_KEY_FORBIDDEN_TOOLS)
    }

    @Test
    fun `api key tools list hides forbidden tools and bearer keeps them`() {
        val notice = McpSchema.Tool.builder().name("work_notice_create").description("d").inputSchema(emptyMap()).build()
        val draft = McpSchema.Tool.builder().name("world_studio_edit_draft").description("d").inputSchema(emptyMap()).build()
        assertFalse(apiKeyToolListVisible(ctx(apiKey = true), notice))
        assertTrue(apiKeyToolListVisible(ctx(apiKey = true), draft))
        assertTrue(apiKeyToolListVisible(ctx(apiKey = false), notice))
        assertTrue(apiKeyToolListVisible(McpTransportContext.EMPTY, notice))
    }

    @Test
    fun `mcpCallerContext carries apiKey from credentials`() {
        val authentication = org.springframework.security.authentication.UsernamePasswordAuthenticationToken
            .authenticated(memberId, "api-key", emptyList())
        val security = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext()
        security.authentication = authentication
        org.springframework.security.core.context.SecurityContextHolder.setContext(security)
        try {
            val caller = mcpCallerContext().requireCaller()
            assertEquals(true, caller.apiKey)
            assertEquals(memberId, caller.memberId)
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext()
        }
    }

    @Test
    fun `anonymous context skips guard`() {
        guardApiKeyToolCall(McpTransportContext.EMPTY, "work_delete", rateLimits)
        verifyNoInteractions(rateLimits)
    }
}
