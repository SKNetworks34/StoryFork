package ai.storyfork.world

import ai.storyfork.world.attachment.client.AttachmentStorageClient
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
import org.mockito.Mockito.`when`
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus

/**
 * 카드·관계 본문 링크 `[글자](card:<uuid>)`가 비작가 출구마다 같은 hideCardLinks로 치환되는지 World에서 확인한다.
 * Content MCP·WorkWorld 통과는 Content WorldCardLinkExitsTest가 포트 대역으로 단언한다.
 */
class WorldCardLinkExitsTest {
    private val worldId = UUID.randomUUID()
    private val revisionId = UUID.randomUUID()
    private val ownerId = UUID.randomUUID()

    private val worlds = mock(StudioWorldRepository::class.java)
    private val revisions = mock(WorldRevisionRepository::class.java)
    private val revisionCards = mock(WorldRevisionCardRepository::class.java)
    private val cardVersions = mock(SettingCardVersionRepository::class.java)
    private val states = mock(WorldRelationshipStateRepository::class.java)
    private val graph = mock(Neo4jRelationshipRepository::class.java)
    private val access = mock(WorkAccessClient::class.java)
    private val links = mock(WorkLinkClient::class.java)
    private val nicknames = mock(CoreNicknameService::class.java)
    private val manager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val publicWorlds = PublicWorldService(
        worlds, revisions, revisionCards, cardVersions, mock(SettingCardImageRepository::class.java), states,
        mock(ExpandedSeedProgressRepository::class.java), graph, nicknames,
        mock(AttachmentStorageClient::class.java), access, links, mock(SearchCandidates::class.java) { null }, manager,
    )

    private fun card(title: String, visibility: String = "public", reveal: Int? = 1, body: String = title): SettingCardVersion {
        val id = UUID.randomUUID()
        return SettingCardVersion(
            cardId = id, worldId = worldId, versionNo = 1,
            fields = CardFields(
                title = title, body = body, cardType = "character",
                semanticMetadata = reveal?.let { mapOf("revealFromEpisode" to it) } ?: emptyMap(),
                visibility = visibility,
            ),
        )
    }

    private val shown = card("보이는", body = "보이는 본문")
    private val hidden = card("숨은", visibility = "private", reveal = null, body = "숨은 본문")
    private val versions = listOf(shown, hidden)
    private val linkToShown = "[동료](card:${shown.cardId})"
    private val linkToHidden = "[비밀](card:${hidden.cardId})"
    private val relation = RelationshipPayload(
        UUID.randomUUID(), shown.cardId, shown.cardId, "structural",
        body = "관계 $linkToHidden 과 $linkToShown", label = "동료",
    )

    init {
        val world = StudioWorld(worldId, ownerId, revisionId, visibility = "public", genre = "genre-01", publishedAt = Instant.parse("2026-11-11T01:02:03Z"))
        `when`(worlds.findById(worldId)).thenReturn(Optional.of(world))
        `when`(nicknames.nicknames(listOf(ownerId.toString()))).thenReturn(mapOf(ownerId.toString() to "작가"))
        val revision = WorldRevision(id = revisionId, worldId = worldId, revisionNo = 1, name = "세계", description = "설명", sealed = true)
        `when`(revisions.findByIdAndWorldId(revisionId, worldId)).thenReturn(revision)
        `when`(revisionCards.findAllByIdRevisionId(revisionId)).thenReturn(versions.map { WorldRevisionCard(RevisionCardKey(revisionId, it.cardId), worldId, it.id) })
        `when`(cardVersions.findAllById(versions.map { it.id })).thenReturn(versions)
        `when`(states.findById(worldId)).thenReturn(Optional.of(WorldRelationshipState(worldId, 1, "creation", "key", "hash", 1, true)))
        listOf(0, 1, 2, null).forEach { e ->
            `when`(graph.read(worldId, e)).thenReturn(RelationshipStateResult(worldId, 1, "key", "hash", listOf(relation)))
        }
        val work = WorkAccessResult("work", ownerId.toString(), "소설", "", 1, "legacy", "public", false, false, null)
        `when`(links.linkedWorkIds(listOf(worldId))).thenReturn(mapOf(worldId to "work"))
        `when`(access.get("work")).thenReturn(work)
        `when`(access.publishedEpisodes("work")).thenReturn(PublishedEpisodeListResponse(listOf(PublishedEpisodeResponse(1, 1, "v1", "1화", "본문"))))
        `when`(access.lastPublishedOfPublicWorks(listOf("work"))).thenReturn(mapOf("work" to 1))
    }

    @Test fun `every outsider exit leaves only the text of a link whose target is not a shown card, and keeps links to shown cards`() {
        val detail = publicWorlds.detail(worldId)
        assertEquals(1, detail.cards.size)
        assertEquals("보이는", detail.cards.single().title)
        val detailBody = detail.relationships.joinToString { it.body }
        assertFalse(detailBody.contains(hidden.cardId.toString()), detailBody)
        assertTrue(detailBody.contains(linkToShown), detailBody)
        assertTrue(detailBody.contains("비밀"), detailBody)

        val wiki = publicWorlds.readerCards("work", worldId, 1)
        assertEquals(setOf("보이는"), wiki.cards.map { it.title }.toSet())
        val wikiBody = wiki.relationships.joinToString { it.body }
        assertFalse(wikiBody.contains(hidden.cardId.toString()), wikiBody)
        assertTrue(wikiBody.contains(linkToShown), wikiBody)

        val inherited = publicWorlds.inheritedWorld("fork", worldId, 1)
        assertEquals(setOf("보이는"), inherited.cards.map { it.title }.toSet())
        // Fork 이어받기는 관계 본문을 비운다. 숨은 UUID만 없는지 본다.
        val inheritedBody = inherited.relationships.joinToString { it.body }
        assertFalse(inheritedBody.contains(hidden.cardId.toString()), inheritedBody)
        assertFalse(inherited.cards.joinToString { it.body } .contains(hidden.cardId.toString()))
    }
}
