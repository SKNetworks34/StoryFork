package ai.storyfork.world

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.attachment.client.AttachmentStorageClient
import ai.storyfork.world.attachment.client.dto.AttachmentObjectResult
import ai.storyfork.world.auth.service.CoreNicknameService
import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.client.dto.PublishedEpisodeListResponse
import ai.storyfork.world.client.dto.PublishedEpisodeResponse
import ai.storyfork.world.client.dto.WorkAccessResult
import ai.storyfork.world.relationship.Neo4jRelationshipRepository
import ai.storyfork.world.search.SearchCandidates
import ai.storyfork.world.service.PublicWorldService
import ai.storyfork.world.service.dto.RelationshipPayload
import ai.storyfork.world.service.dto.RelationshipStateResult
import ai.storyfork.world.studio.entity.CardFields
import ai.storyfork.world.studio.entity.RevisionCardKey
import ai.storyfork.world.studio.entity.SettingCardImage
import ai.storyfork.world.studio.entity.SettingCardVersion
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.entity.WorldRelationshipState
import ai.storyfork.world.studio.entity.WorldRevision
import ai.storyfork.world.studio.entity.WorldRevisionCard
import ai.storyfork.world.studio.repository.ExpandedSeedProgressRepository
import ai.storyfork.world.studio.repository.SettingCardImageRepository
import ai.storyfork.world.studio.repository.SettingCardVersionRepository
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldRelationshipStateRepository
import ai.storyfork.world.studio.repository.WorldRevisionCardRepository
import ai.storyfork.world.studio.repository.WorldRevisionRepository
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus

/**
 * 비작가 출구(공개 상세·목록·이미지·독자 위키·Fork 이어받기)가 같은 공개 기준(DEC-53)을 쓰는지 World PublicWorldService에서 확인한다.
 * Content MCP·WorkWorld 통과는 Content WorldCardRevealExitsTest가 포트 대역으로 단언한다.
 */
class WorldCardRevealExitsTest {
    private val n = 3
    private val worldId = UUID.randomUUID()
    private val revisionId = UUID.randomUUID()

    private val worlds = mock(StudioWorldRepository::class.java)
    private val revisions = mock(WorldRevisionRepository::class.java)
    private val revisionCards = mock(WorldRevisionCardRepository::class.java)
    private val cardVersions = mock(SettingCardVersionRepository::class.java)
    private val images = mock(SettingCardImageRepository::class.java)
    private val states = mock(WorldRelationshipStateRepository::class.java)
    private val graph = mock(Neo4jRelationshipRepository::class.java)
    private val access = mock(WorkAccessClient::class.java)
    private val links = mock(WorkLinkClient::class.java)
    private val storage = mock(AttachmentStorageClient::class.java)
    private val nicknames = mock(CoreNicknameService::class.java)
    private val manager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val publicWorlds = PublicWorldService(
        worlds, revisions, revisionCards, cardVersions, images, states,
        mock(ExpandedSeedProgressRepository::class.java), graph, nicknames,
        storage, access, links, mock(SearchCandidates::class.java) { null }, manager,
    )
    private val ownerId = UUID.randomUUID()

    private inner class Combo(val title: String, visibility: String, reveal: Int?) {
        val image: UUID = UUID.randomUUID()
        val version = SettingCardVersion(
            cardId = UUID.randomUUID(), worldId = worldId, versionNo = 1,
            fields = CardFields(
                title = title, body = "${title} 본문", cardType = "character",
                semanticMetadata = mapOf<String, Any?>("imageId" to image.toString()) +
                    (reveal?.let { mapOf("revealFromEpisode" to it) } ?: emptyMap()),
                visibility = visibility,
            ),
        )
    }
    private val privateAtN = Combo("비공개3", "private", n)
    private val publicAtN = Combo("공개3", "public", n)
    private val publicOnly = Combo("공개만", "public", null)
    private val authorOnly = Combo("작가전용", "private", null)
    private val combos = listOf(privateAtN, publicAtN, publicOnly, authorOnly)

    private class Edge(val from: Int, val relation: RelationshipPayload)
    private fun edge(from: Int, a: Combo, b: Combo, label: String, body: String = "") =
        Edge(from, RelationshipPayload(UUID.randomUUID(), a.version.cardId, b.version.cardId, "structural", label = label, body = body))
    private val edges = listOf(
        edge(1, publicOnly, publicAtN, "동료"),
        edge(1, publicOnly, authorOnly, "작가만 아는 사이"),
        edge(n, publicOnly, privateAtN, "정체", "3화에 밝혀진 사실"),
        edge(5, publicOnly, publicAtN, "5화의 반전", "스포일러"),
    )
    private fun asOf(episode: Int?) = edges.filter { episode == null || it.from <= episode }.map { it.relation }

    private val noNovel = -1
    private val shownTitles = mapOf(n - 1 to setOf("공개만"), n to setOf("비공개3", "공개3", "공개만"), noNovel to combos.map { it.title }.toSet())
    private val shownLabels = mapOf(n - 1 to emptySet<String>(), n to setOf("동료", "정체"), noNovel to setOf("동료", "작가만 아는 사이", "정체", "5화의 반전"))

    init {
        val world = StudioWorld(worldId, ownerId, revisionId, visibility = "public", genre = "genre-01", publishedAt = Instant.parse("2026-11-11T01:02:03Z"))
        `when`(worlds.findById(worldId)).thenReturn(Optional.of(world))
        `when`(nicknames.nicknames(listOf(ownerId.toString()))).thenReturn(mapOf(ownerId.toString() to "작가"))
        val revision = WorldRevision(id = revisionId, worldId = worldId, revisionNo = 3, name = "세계", description = "설명", sealed = true)
        val state = WorldRelationshipState(worldId, 3, "creation", "key", "hash", 1, true)
        `when`(revisions.findByIdAndWorldId(revisionId, worldId)).thenReturn(revision)
        `when`(revisionCards.findAllByIdRevisionId(revisionId)).thenReturn(combos.map { WorldRevisionCard(RevisionCardKey(revisionId, it.version.cardId), worldId, it.version.id) })
        `when`(cardVersions.findAllById(combos.map { it.version.id })).thenReturn(combos.map { it.version })
        `when`(states.findById(worldId)).thenReturn(Optional.of(state))
        listOf<Int?>(null, 0, 1, 2, 3, 4, 5, 9).forEach { e -> `when`(graph.read(worldId, e)).thenReturn(RelationshipStateResult(worldId, 3, "key", "hash", asOf(e))) }
        combos.forEach {
            `when`(images.findById(it.image)).thenReturn(Optional.of(SettingCardImage(it.image, worldId, "world-card-images/${it.image}", "image/png")))
            `when`(storage.read("world-card-images/${it.image}")).thenReturn(AttachmentObjectResult(byteArrayOf(1)))
        }
        val page = PageRequest.of(0, 24)
        `when`(worlds.listed(page)).thenReturn(PageImpl(listOf(world), page, 1))
        `when`(revisions.findAllById(listOf(revisionId))).thenReturn(listOf(revision))
        `when`(revisionCards.cardVersionsOf(listOf(revisionId))).thenReturn(combos.map { arrayOf<Any>(revisionId, it.version) })
        `when`(states.findAllById(listOf(worldId))).thenReturn(listOf(state))
    }

    private fun link(published: Int, visibility: String = "public") {
        val result = WorkAccessResult("work", "owner", "연결된 소설", "", 1, "legacy-world", visibility, false, false, null)
        val episodes = PublishedEpisodeListResponse((1..published).map { PublishedEpisodeResponse(it, 1, "v$it", "${it}화", "본문") })
        `when`(links.linkedWorkIds(listOf(worldId))).thenReturn(mapOf(worldId to "work"))
        `when`(access.get("work")).thenReturn(result)
        `when`(access.publishedEpisodes("work")).thenReturn(episodes)
        `when`(access.lastPublishedOfPublicWorks(listOf("work"))).thenReturn(if (visibility == "public") mapOf("work" to published) else emptyMap())
    }

    private class Seen(val titles: Set<String>, val labels: Set<String>, val bodies: Set<String>)
    private fun assertSeen(exit: String, seen: Seen, basis: Int) {
        assertEquals(shownTitles.getValue(basis), seen.titles, "${exit} 카드 @${basis}")
        assertEquals(shownLabels.getValue(basis), seen.labels, "${exit} 관계 @${basis}")
        if (basis != noNovel) assertFalse("스포일러" in seen.bodies, "${exit} 뒤 회차 관계 본문 @${basis}")
    }
    private fun detail() = publicWorlds.detail(worldId).let { r -> Seen(r.cards.map { it.title }.toSet(), r.relationships.map { it.label }.toSet(), r.relationships.map { it.body }.toSet()) }
    private fun wiki(basis: Int) = publicWorlds.readerCards("work", worldId, basis).let { r -> Seen(r.cards.map { it.title }.toSet(), r.relationships.map { it.label }.toSet(), r.relationships.map { it.body }.toSet()) }
    private fun inherited(basis: Int) = publicWorlds.inheritedWorld("fork", worldId, basis).let { r -> Seen(r.cards.map { it.title }.toSet(), r.relationships.map { it.label }.toSet(), r.relationships.map { it.body }.toSet()) }
    private fun openImages(read: (UUID) -> Any) = combos.filter {
        try { read(it.image); true } catch (e: ContentFailure) { assertEquals(404, e.status); false }
    }.map { it.title }.toSet()

    @Test fun `every outsider exit shows the same cards and relations for the four visibility combinations at the basis episode before and at N`() {
        listOf(n - 1, n).forEach { basis ->
            link(published = basis)
            assertSeen("위키", wiki(basis), basis)
            assertSeen("공개 상세", detail(), basis)
            assertSeen("Fork", inherited(basis), basis)
            val item = publicWorlds.list(null, null, null, null).items.single()
            assertEquals(shownTitles.getValue(basis).size, item.cardCount, "목록 카드 수 @${basis}")
            assertEquals(shownLabels.getValue(basis).size, item.relationshipCount, "목록 관계 수 @${basis}")
            assertEquals(shownTitles.getValue(basis), openImages { publicWorlds.cardImage(worldId, it) }, "공개 이미지 @${basis}")
            assertEquals(shownTitles.getValue(basis), openImages { publicWorlds.readerCardImage(worldId, basis, it) }, "독자 이미지 @${basis}")
        }
        verify(graph, never()).read(worldId, null)
    }

    @Test fun `a request for a later episode than the last published one reveals nothing more`() {
        link(published = n - 1)
        assertSeen("위키 upto=초과", wiki(n - 1), n - 1)
        assertEquals(setOf("공개만"), openImages { publicWorlds.readerCardImage(worldId, n - 1, it) })
    }

    @Test fun `a world without a linked novel shows every active card on every public exit whatever its setting`() {
        assertSeen("공개 상세", detail(), noNovel)
        assertEquals(shownTitles.getValue(noNovel), openImages { publicWorlds.cardImage(worldId, it) }, "공개 이미지")
        val item = publicWorlds.list(null, null, null, null).items.single()
        assertEquals(shownTitles.getValue(noNovel).size, item.cardCount, "목록 카드 수")
        assertEquals(shownLabels.getValue(noNovel).size, item.relationshipCount, "목록 관계 수")
        verify(graph, never()).read(worldId, 1)
    }

    @Test fun `linking a novel brings the card rules back, and unpublishing the last episode hides the cards again`() {
        link(published = n)
        assertSeen("공개 상세 3화 발행", detail(), n)
        assertEquals(shownTitles.getValue(n), wiki(n).titles)
        link(published = n - 1)
        assertSeen("공개 상세 발행 중단", detail(), n - 1)
        assertSeen("위키 발행 중단", wiki(n - 1), n - 1)
        assertEquals(shownTitles.getValue(n - 1).size, publicWorlds.list(null, null, null, null).items.single().cardCount)
        link(published = 0)
        assertTrue(detail().titles.isEmpty())
        link(published = n, visibility = "private")
        assertTrue(detail().titles.isEmpty())
        assertTrue(openImages { publicWorlds.cardImage(worldId, it) }.isEmpty())
    }
}
