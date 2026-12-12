package ai.storyfork.content.world

import ai.storyfork.content.mcp.McpChangeNotice
import ai.storyfork.content.mcp.WorldStudioMcpTools
import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.world.service.dto.PublicWorldRelationshipResponse
import ai.storyfork.content.world.service.dto.PublicWorldResponse
import ai.storyfork.content.world.service.dto.ReaderWorldCardsResponse
import ai.storyfork.content.world.service.dto.InheritedWorldResponse
import ai.storyfork.content.world.service.dto.RelationshipPayload
import ai.storyfork.content.worldclient.PublicWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest
import io.modelcontextprotocol.spec.McpSchema.TextContent
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders

/**
 * Content MCP·독자 위키·Fork 이어받기가 World 포트가 이미 치환한 링크 본문을 다시 건드리지 않는지 확인한다.
 * World hideCardLinks 자체는 world-service [WorldCardLinkExitsTest]가 담당한다.
 */
class WorldCardLinkExitsTest {
    private val worldId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val hiddenId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val shownId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
    private val publicWorlds = mock(PublicWorldClient::class.java)
    private val workWorlds = mock(WorkWorldService::class.java)
    private val specs = SyncMcpAnnotationProviders.statelessToolSpecifications(
        listOf<Any>(WorldStudioMcpTools(mock(WorldStudioClient::class.java), workWorlds, publicWorlds, mock(McpChangeNotice::class.java))),
    )

    private fun mcp(tool: String, args: Map<String, Any?>): String {
        val result = specs.single { it.tool().name() == tool }.callHandler()
            .apply(McpTransportContext.EMPTY, CallToolRequest.builder(tool).arguments(args).build())
        assertNotEquals(true, result.isError(), tool)
        return (result.content().single() as TextContent).text()
    }

    @Test fun `every outsider exit leaves only the text of a link whose target is not a shown card, and keeps links to shown cards`() {
        val linkToShown = "[동료](card:$shownId)"
        val scrubbed = "관계 비밀 과 $linkToShown"
        val detail = PublicWorldResponse(
            worldId, "세계", "설명", null, "작가", "2026-11-11T01:02:03Z", 1, emptyList(),
            listOf(PublicWorldRelationshipResponse(UUID.randomUUID(), shownId, shownId, "동료", body = scrubbed)),
            "current",
        )
        `when`(publicWorlds.detail(worldId, true)).thenReturn(detail)
        val text = mcp("world_studio_public_read", mapOf("id" to worldId.toString()))
        assertFalse(text.contains(hiddenId.toString()), text)
        assertTrue(text.contains(linkToShown), text)

        val wiki = ReaderWorldCardsResponse(
            "work", worldId, 1, emptyList(),
            listOf(PublicWorldRelationshipResponse(UUID.randomUUID(), shownId, shownId, "동료", body = scrubbed)),
        )
        `when`(workWorlds.readerCards("work", null)).thenReturn(wiki)
        assertSame(wiki, workWorlds.readerCards("work", null))
        assertTrue(wiki.relationships.single().body.contains(linkToShown))
        assertFalse(wiki.relationships.single().body.contains(hiddenId.toString()))

        val inherited = InheritedWorldResponse(
            "fork", worldId, 1, emptyList(),
            listOf(RelationshipPayload(UUID.randomUUID(), shownId, shownId, "structural", body = scrubbed, label = "동료")),
        )
        `when`(workWorlds.inheritedWorld("fork", "owner", null)).thenReturn(inherited)
        assertSame(inherited, workWorlds.inheritedWorld("fork", "owner", null))
        assertTrue(inherited.relationships.single().body.contains(linkToShown))
        assertFalse(inherited.relationships.single().body.contains(hiddenId.toString()))
    }
}
