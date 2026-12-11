package ai.storyfork.content.world

import ai.storyfork.content.fork.entity.ForkWorldReferenceEntity
import ai.storyfork.content.fork.repository.ForkWorldReferenceRepository
import ai.storyfork.content.fork.service.dto.SourceResponse
import ai.storyfork.content.mcp.McpChangeNotice
import ai.storyfork.content.mcp.WorldStudioMcpTools
import ai.storyfork.content.publication.service.PublicationService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.publication.service.dto.PublishedEpisodeResponse
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.world.service.WorldService
import ai.storyfork.content.world.service.dto.InheritedWorldResponse
import ai.storyfork.content.world.service.dto.PublicWorldPageResponse
import ai.storyfork.content.world.service.dto.PublicWorldResponse
import ai.storyfork.content.world.service.dto.PublicWorldSummaryResponse
import ai.storyfork.content.world.service.dto.ReaderWorldCardResponse
import ai.storyfork.content.world.service.dto.ReaderWorldCardsResponse
import ai.storyfork.content.worldclient.PublicWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest
import io.modelcontextprotocol.spec.McpSchema.TextContent
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/**
 * Content 출구(독자 위키·Fork 이어받기·MCP)가 World 포트 결과를 거르거나 되살리지 않는지 확인한다.
 * World 공개 기준 불변식은 world-service [WorldCardRevealExitsTest]가 담당한다.
 */
class WorldCardRevealExitsTest {
    private val n = 3
    private val owner = "11111111-1111-1111-1111-111111111111"
    private val worldId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val publicWorlds = mock(PublicWorldClient::class.java)
    private val access = mock(WorkAccessService::class.java)
    private val publication = mock(PublicationService::class.java)
    private val works = mock(WorkRepository::class.java)
    private val references = mock(ForkWorldReferenceRepository::class.java)
    private val manager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val workWorlds = WorkWorldService(
        access, works, publication, mock(WorldStudioClient::class.java), publicWorlds, references,
        mock(WorldService::class.java), TransactionTemplate(manager),
    )
    private val specs = SyncMcpAnnotationProviders.statelessToolSpecifications(
        listOf<Any>(WorldStudioMcpTools(mock(WorldStudioClient::class.java), workWorlds, publicWorlds, mock(McpChangeNotice::class.java))),
    )

    @AfterEach fun clear() = SecurityContextHolder.clearContext()

    private val shownAtN = setOf("비공개3", "공개3", "공개만")
    private val shownBefore = setOf("공개만")

    private fun readerCard(title: String) =
        ReaderWorldCardResponse(UUID.randomUUID(), title, "", "character", emptyList(), emptyList(), 1)

    private fun link(published: Int) {
        `when`(access.get("work")).thenReturn(
            WorkAccessResult("work", owner, "소설", "", 1, "legacy", "public", false, false, null, worldLinked = true),
        )
        `when`(works.findById("work")).thenReturn(Optional.of(WorkEntity(id = "work", ownerId = owner, title = "소설", worldStudioId = worldId)))
        `when`(publication.publishedEpisodes("work")).thenReturn(
            PublishedEpisodeListResponse((1..published).map { PublishedEpisodeResponse(it, 1, "v$it", "${it}화", "본문") }),
        )
    }

    private fun fork(basis: Int) {
        `when`(access.own("fork", owner)).thenReturn(
            WorkAccessResult("fork", owner, "분기", "", 1, "legacy", "private", false, false, SourceResponse("work", "원작", basis, 1, "")),
        )
        `when`(works.findById("fork")).thenReturn(Optional.of(WorkEntity(id = "fork", ownerId = owner, title = "분기")))
        `when`(works.findById("work")).thenReturn(Optional.of(WorkEntity(id = "work", ownerId = owner, title = "원작", worldStudioId = worldId)))
        `when`(references.findById("fork")).thenReturn(Optional.of(ForkWorldReferenceEntity("fork", "legacy-world", "following")))
    }

    private fun mcp(tool: String, args: Map<String, Any?>): String {
        val result = specs.single { it.tool().name() == tool }.callHandler()
            .apply(McpTransportContext.EMPTY, CallToolRequest.builder(tool).arguments(args).build())
        assertNotEquals(true, result.isError(), tool)
        return (result.content().single() as TextContent).text()
    }

    @Test fun `every outsider exit shows the same cards and relations for the four visibility combinations at the basis episode before and at N`() {
        listOf(n - 1 to shownBefore, n to shownAtN).forEach { (basis, titles) ->
            link(published = basis)
            fork(basis)
            val wikiBody = ReaderWorldCardsResponse("work", worldId, basis, titles.map { readerCard(it) })
            `when`(publicWorlds.readerCards("work", worldId, basis)).thenReturn(wikiBody)
            assertSame(wikiBody, workWorlds.readerCards("work", null))
            assertSame(wikiBody, workWorlds.readerCards("work", basis.toString()))

            val inheritedBody = InheritedWorldResponse("fork", worldId, basis)
            `when`(publicWorlds.inheritedWorld("fork", worldId, basis)).thenReturn(inheritedBody)
            assertSame(inheritedBody, workWorlds.inheritedWorld("fork", owner, null))

            val detail = PublicWorldResponse(
                worldId, "세계", "설명", "genre-01", "작가", "2026-11-11T01:02:03Z", 3, emptyList(), emptyList(), "current",
            )
            `when`(publicWorlds.detail(worldId, true)).thenReturn(detail)
            `when`(publicWorlds.list(null, null, null, null, true)).thenReturn(
                PublicWorldPageResponse(
                    listOf(PublicWorldSummaryResponse(worldId, "세계", "설명", "genre-01", "작가", titles.size, titles.size, "2026-11-11T01:02:03Z")),
                    0, 24, 1,
                ),
            )
            assertTrue(mcp("world_studio_public_read", mapOf("id" to worldId.toString())).contains("\"id\":\"$worldId\""))
            assertTrue(mcp("world_studio_public_list", emptyMap()).contains("\"cardCount\":${titles.size}"))
        }
    }

    @Test fun `a request for a later episode than the last published one reveals nothing more`() {
        link(published = n - 1)
        val capped = ReaderWorldCardsResponse("work", worldId, n - 1, listOf(readerCard("공개만")))
        `when`(publicWorlds.readerCards("work", worldId, n - 1)).thenReturn(capped)
        assertSame(capped, workWorlds.readerCards("work", "2147483647"))
        verify(publicWorlds).readerCards("work", worldId, n - 1)
        verify(publicWorlds, never()).readerCards("work", worldId, n)
    }

    @Test fun `a world without a linked novel shows every active card on every public exit whatever its setting`() {
        val detail = PublicWorldResponse(
            worldId, "세계", "설명", null, "작가", "2026-11-11T01:02:03Z", 3, emptyList(), emptyList(), "current",
        )
        `when`(publicWorlds.detail(worldId, true)).thenReturn(detail)
        `when`(publicWorlds.list(null, null, null, null, true)).thenReturn(
            PublicWorldPageResponse(
                listOf(PublicWorldSummaryResponse(worldId, "세계", "설명", null, "작가", 4, 0, "2026-11-11T01:02:03Z")),
                0, 24, 1,
            ),
        )
        assertTrue(mcp("world_studio_public_list", emptyMap()).contains("\"cardCount\":4"))
        assertFalse(mcp("world_studio_public_read", mapOf("id" to worldId.toString())).contains("작가전용"))
    }

    @Test fun `linking a novel brings the card rules back, and unpublishing the last episode hides the cards again`() {
        link(published = n)
        val open = ReaderWorldCardsResponse("work", worldId, n, shownAtN.map { readerCard(it) })
        `when`(publicWorlds.readerCards("work", worldId, n)).thenReturn(open)
        assertEquals(shownAtN, workWorlds.readerCards("work", null).cards.map { it.title }.toSet())
        link(published = n - 1)
        val closed = ReaderWorldCardsResponse("work", worldId, n - 1, shownBefore.map { readerCard(it) })
        `when`(publicWorlds.readerCards("work", worldId, n - 1)).thenReturn(closed)
        assertEquals(shownBefore, workWorlds.readerCards("work", null).cards.map { it.title }.toSet())
    }
}
