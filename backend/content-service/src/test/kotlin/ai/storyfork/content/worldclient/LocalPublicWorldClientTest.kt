package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.PublicWorldService
import ai.storyfork.content.world.service.dto.InheritedSource
import ai.storyfork.content.world.service.dto.InheritedWorldResponse
import ai.storyfork.content.world.service.dto.PublicWorldCardSearchResponse
import ai.storyfork.content.world.service.dto.PublicWorldPageResponse
import ai.storyfork.content.world.service.dto.PublicWorldRelationshipsResponse
import ai.storyfork.content.world.service.dto.PublicWorldResponse
import ai.storyfork.content.world.service.dto.PublicWorldSearchEntry
import ai.storyfork.content.world.service.dto.ReaderWorldCardListResponse
import ai.storyfork.content.world.service.dto.ReaderWorldCardsResponse
import ai.storyfork.content.world.service.dto.WorldCoverImage
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** LocalPublicWorldClient가 PublicWorldService에 같은 인자로 위임하고 결과를 그대로 돌려준다. */
class LocalPublicWorldClientTest {
    private val worlds = mock(PublicWorldService::class.java)
    private val client = LocalPublicWorldClient(worlds)
    private val work = "work"
    private val world = UUID.randomUUID()
    private val card = UUID.randomUUID()
    private val image = UUID.randomUUID()
    private val cards = mock(ReaderWorldCardsResponse::class.java)
    private val list = mock(ReaderWorldCardListResponse::class.java)
    private val relations = mock(PublicWorldRelationshipsResponse::class.java)
    private val inherited = mock(InheritedWorldResponse::class.java)
    private val source = mock(InheritedSource::class.java)
    private val cover = WorldCoverImage(byteArrayOf(1), "image/png")
    private val entry = mock(PublicWorldSearchEntry::class.java)

    @Test
    fun `every method delegates with the same arguments and returns the same result`() {
        `when`(worlds.searchEntries()).thenReturn(listOf(entry))
        `when`(worlds.readerCards(work, world, 2, true)).thenReturn(cards)
        `when`(worlds.readerCardList(work, world, 2)).thenReturn(list)
        `when`(worlds.readerRelationships(world, 2, card)).thenReturn(relations)
        `when`(worlds.inheritedWorld(work, world, 2)).thenReturn(inherited)
        `when`(worlds.inheritedSource(work, world, 2)).thenReturn(source)
        `when`(worlds.readerCardImage(world, 2, image)).thenReturn(cover)
        `when`(worlds.hiddenCardTitles(world, 2)).thenReturn(listOf("hidden"))
        assertEquals(listOf(entry), client.searchEntries())
        assertSame(cards, client.readerCards(work, world, 2))
        assertSame(list, client.readerCardList(work, world, 2))
        assertSame(relations, client.readerRelationships(world, 2, card))
        assertSame(inherited, client.inheritedWorld(work, world, 2))
        assertSame(source, client.inheritedSource(work, world, 2))
        assertSame(cover, client.readerCardImage(world, 2, image))
        assertEquals(listOf("hidden"), client.hiddenCardTitles(world, 2))
        verify(worlds).searchEntries()
        verify(worlds).readerCards(work, world, 2, true)
        verify(worlds).readerCardList(work, world, 2)
        verify(worlds).readerRelationships(world, 2, card)
        verify(worlds).inheritedWorld(work, world, 2)
        verify(worlds).inheritedSource(work, world, 2)
        verify(worlds).readerCardImage(world, 2, image)
        verify(worlds).hiddenCardTitles(world, 2)
    }

    @Test
    fun `MCP public methods delegate with the same arguments`() {
        val page = mock(PublicWorldPageResponse::class.java)
        val search = mock(PublicWorldCardSearchResponse::class.java)
        val detail = mock(PublicWorldResponse::class.java)
        `when`(worlds.list("genre-01", null, "1", "10", true)).thenReturn(page)
        `when`(worlds.cards("q", "0", "24")).thenReturn(search)
        `when`(worlds.detail(world, true)).thenReturn(detail)
        assertSame(page, client.list("genre-01", null, "1", "10"))
        assertSame(search, client.cards("q", "0", "24"))
        assertSame(detail, client.detail(world))
        verify(worlds).list("genre-01", null, "1", "10", true)
        verify(worlds).cards("q", "0", "24")
        verify(worlds).detail(world, true)
    }
}
