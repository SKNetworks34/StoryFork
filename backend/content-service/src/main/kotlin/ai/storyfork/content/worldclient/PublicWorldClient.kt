package ai.storyfork.content.worldclient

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

/**
 * Content가 공개·독자·이어받기·검색 색인용 세계관 읽기에 쓰는 포트다. 지금은 같은 프로세스 위임이고, 이후 world-service HTTP로 바뀐다.
 */
interface PublicWorldClient {
    fun searchEntries(): List<PublicWorldSearchEntry>
    fun list(genre: String?, q: String?, page: String?, size: String?, withRelations: Boolean = true): PublicWorldPageResponse
    fun cards(q: String?, page: String?, size: String?): PublicWorldCardSearchResponse
    fun detail(id: UUID, withRelations: Boolean = true): PublicWorldResponse
    fun readerCards(workId: String, worldId: UUID, upto: Int, withRelations: Boolean = true): ReaderWorldCardsResponse
    fun readerCardList(workId: String, worldId: UUID, upto: Int): ReaderWorldCardListResponse
    fun readerRelationships(worldId: UUID, upto: Int, card: UUID): PublicWorldRelationshipsResponse
    fun inheritedWorld(workId: String, worldId: UUID, upto: Int): InheritedWorldResponse
    fun inheritedSource(workId: String, worldId: UUID, upto: Int): InheritedSource?
    fun readerCardImage(worldId: UUID, upto: Int, imageId: UUID): WorldCoverImage
    fun hiddenCardTitles(worldId: UUID, upto: Int): List<String>
}
