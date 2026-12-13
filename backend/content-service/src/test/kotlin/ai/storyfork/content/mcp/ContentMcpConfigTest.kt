package ai.storyfork.content.mcp

import ai.storyfork.content.auth.service.CoreMcpRateLimitService
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.server.McpStatelessServerFeatures
import io.modelcontextprotocol.server.McpStatelessSyncServer
import io.modelcontextprotocol.spec.McpSchema
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.SmartInitializingSingleton

/** beanName `toolSpecs` 후처리기가 api-key의 금지 도구를 오류 결과로 바꾼다. */
class ContentMcpConfigTest {
    @Test
    fun `API_KEY_FORBIDDEN_TOOLS is a subset of registered McpTool names`() {
        val registered = listOf(
            WorkMcpTools::class.java,
            EpisodeMcpTools::class.java,
            StoryPlanMcpTools::class.java,
            WorldMcpTools::class.java,
            WorldStudioMcpTools::class.java,
        ).flatMap { type ->
            type.declaredMethods.mapNotNull { method ->
                method.getAnnotation(McpTool::class.java)?.name?.takeIf { it.isNotBlank() }
            }
        }.toSet()
        val missing = API_KEY_FORBIDDEN_TOOLS - registered
        assertTrue(missing.isEmpty()) { "API_KEY_FORBIDDEN_TOOLS not registered: $missing" }
    }

    @Test
    fun `toolSpecs post processor returns error result for api-key work_delete`() {
        @Suppress("UNCHECKED_CAST")
        val provider = mock(ObjectProvider::class.java) as ObjectProvider<CoreMcpRateLimitService>
        `when`(provider.ifAvailable).thenReturn(null)

        val original = McpStatelessServerFeatures.SyncToolSpecification(
            McpSchema.Tool.builder().name("work_delete").description("d").inputSchema(emptyMap()).build(),
        ) { _, _ ->
            McpSchema.CallToolResult.builder().addTextContent("ok").build()
        }
        val processor = ContentMcpConfig().apiKeyToolGuardPostProcessor(provider, servers(null))
        @Suppress("UNCHECKED_CAST")
        val wrapped = processor.postProcessAfterInitialization(listOf(original), "toolSpecs")
            as List<McpStatelessServerFeatures.SyncToolSpecification>

        val caller = McpCaller(UUID.randomUUID().toString(), false, apiKey = true)
        val ctx = McpTransportContext.create(mapOf("storyfork.mcp.caller" to caller))
        val result = wrapped.single().callHandler().apply(ctx, McpSchema.CallToolRequest.builder("work_delete").build())
        assertTrue(result.isError)
        assertEquals(true, result.content().any { it.toString().contains("API_KEY_TOOL_FORBIDDEN") || it.toString().contains("이 도구") })
    }

    @Test
    fun `startup fails only when an MCP server exists and the guard was never applied`() {
        @Suppress("UNCHECKED_CAST")
        val limits = mock(ObjectProvider::class.java) as ObjectProvider<CoreMcpRateLimitService>
        val withServer = ContentMcpConfig().apiKeyToolGuardPostProcessor(limits, servers(mock(McpStatelessSyncServer::class.java)))
        assertThrows(IllegalStateException::class.java) { (withServer as SmartInitializingSingleton).afterSingletonsInstantiated() }
        val noServer = ContentMcpConfig().apiKeyToolGuardPostProcessor(limits, servers(null))
        (noServer as SmartInitializingSingleton).afterSingletonsInstantiated()
    }

    @Suppress("UNCHECKED_CAST")
    private fun servers(server: McpStatelessSyncServer?): ObjectProvider<McpStatelessSyncServer> {
        val provider = mock(ObjectProvider::class.java) as ObjectProvider<McpStatelessSyncServer>
        `when`(provider.ifAvailable).thenReturn(server)
        return provider
    }
}
