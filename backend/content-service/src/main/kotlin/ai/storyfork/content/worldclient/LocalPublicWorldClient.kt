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
import org.springframework.stereotype.Component

/** 같은 프로세스의 PublicWorldService에 위임한다. */
@Component
class LocalPublicWorldClient(private val worlds: PublicWorldService) : PublicWorldClient {
    override fun searchEntries(): List<PublicWorldSearchEntry> = worlds.searchEntries()
    override fun list(genre: String?, q: String?, page: String?, size: String?, withRelations: Boolean): PublicWorldPageResponse =
        worlds.list(genre, q, page, size, withRelations)
    override fun cards(q: String?, page: String?, size: String?): PublicWorldCardSearchResponse = worlds.cards(q, page, size)
    override fun detail(id: UUID, withRelations: Boolean): PublicWorldResponse = worlds.detail(id, withRelations)
    override fun readerCards(workId: String, worldId: UUID, upto: Int, withRelations: Boolean): ReaderWorldCardsResponse =
        worlds.readerCards(workId, worldId, upto, withRelations)
    override fun readerCardList(workId: String, worldId: UUID, upto: Int): ReaderWorldCardListResponse =
        worlds.readerCardList(workId, worldId, upto)
    override fun readerRelationships(worldId: UUID, upto: Int, card: UUID): PublicWorldRelationshipsResponse =
        worlds.readerRelationships(worldId, upto, card)
    override fun inheritedWorld(workId: String, worldId: UUID, upto: Int): InheritedWorldResponse =
        worlds.inheritedWorld(workId, worldId, upto)
    override fun inheritedSource(workId: String, worldId: UUID, upto: Int): InheritedSource? =
        worlds.inheritedSource(workId, worldId, upto)
    override fun readerCardImage(worldId: UUID, upto: Int, imageId: UUID): WorldCoverImage =
        worlds.readerCardImage(worldId, upto, imageId)
    override fun hiddenCardTitles(worldId: UUID, upto: Int): List<String> = worlds.hiddenCardTitles(worldId, upto)
}
