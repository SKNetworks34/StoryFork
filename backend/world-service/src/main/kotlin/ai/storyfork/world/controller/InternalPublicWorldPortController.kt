package ai.storyfork.world.controller

import ai.storyfork.world.service.PublicWorldService
import ai.storyfork.world.service.dto.InheritedSource
import ai.storyfork.world.service.dto.InheritedWorldResponse
import ai.storyfork.world.service.dto.PublicWorldCardSearchResponse
import ai.storyfork.world.service.dto.PublicWorldPageResponse
import ai.storyfork.world.service.dto.PublicWorldRelationshipsResponse
import ai.storyfork.world.service.dto.PublicWorldResponse
import ai.storyfork.world.service.dto.PublicWorldSearchEntry
import ai.storyfork.world.service.dto.ReaderWorldCardListResponse
import ai.storyfork.world.service.dto.ReaderWorldCardsResponse
import ai.storyfork.world.service.dto.WorldCoverImage
import java.util.UUID
import org.springframework.web.bind.annotation.*

/** Content → PublicWorld 포트(§9.1). */
@RestController
class InternalPublicWorldPortController(private val publicWorlds: PublicWorldService) {
    @GetMapping("/internal/v1/content-port/public-worlds/search-entries")
    fun searchEntries(): List<PublicWorldSearchEntry> = publicWorlds.searchEntries()

    @GetMapping("/internal/v1/content-port/public-worlds")
    fun list(
        @RequestParam(required = false) genre: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) page: String?,
        @RequestParam(required = false) size: String?,
        @RequestParam(defaultValue = "true") withRelations: Boolean,
    ): PublicWorldPageResponse = publicWorlds.list(genre, q, page, size, withRelations)

    @GetMapping("/internal/v1/content-port/public-worlds/cards")
    fun cards(
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) page: String?,
        @RequestParam(required = false) size: String?,
    ): PublicWorldCardSearchResponse = publicWorlds.cards(q, page, size)

    @GetMapping("/internal/v1/content-port/public-worlds/{id}")
    fun detail(@PathVariable id: UUID, @RequestParam(defaultValue = "true") withRelations: Boolean): PublicWorldResponse =
        publicWorlds.detail(id, withRelations)

    @GetMapping("/internal/v1/content-port/works/{workId}/reader-cards")
    fun readerCards(
        @PathVariable workId: String,
        @RequestParam worldId: UUID,
        @RequestParam upto: Int,
        @RequestParam(defaultValue = "true") withRelations: Boolean,
    ): ReaderWorldCardsResponse = publicWorlds.readerCards(workId, worldId, upto, withRelations)

    @GetMapping("/internal/v1/content-port/works/{workId}/reader-card-list")
    fun readerCardList(
        @PathVariable workId: String,
        @RequestParam worldId: UUID,
        @RequestParam upto: Int,
    ): ReaderWorldCardListResponse = publicWorlds.readerCardList(workId, worldId, upto)

    @GetMapping("/internal/v1/content-port/public-worlds/{id}/relationships")
    fun readerRelationships(
        @PathVariable id: UUID,
        @RequestParam upto: Int,
        @RequestParam card: UUID,
    ): PublicWorldRelationshipsResponse = publicWorlds.readerRelationships(id, upto, card)

    @GetMapping("/internal/v1/content-port/works/{workId}/inherited-world")
    fun inheritedWorld(
        @PathVariable workId: String,
        @RequestParam worldId: UUID,
        @RequestParam upto: Int,
    ): InheritedWorldResponse = publicWorlds.inheritedWorld(workId, worldId, upto)

    @GetMapping("/internal/v1/content-port/works/{workId}/inherited-source")
    fun inheritedSource(
        @PathVariable workId: String,
        @RequestParam worldId: UUID,
        @RequestParam upto: Int,
    ): InheritedSource? = publicWorlds.inheritedSource(workId, worldId, upto)

    @GetMapping("/internal/v1/content-port/public-worlds/{id}/card-images/{imageId}")
    fun readerCardImage(
        @PathVariable id: UUID,
        @PathVariable imageId: UUID,
        @RequestParam upto: Int,
    ): WorldCoverImage = publicWorlds.readerCardImage(id, upto, imageId)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/hidden-card-titles")
    fun hiddenCardTitles(@PathVariable id: UUID, @RequestParam upto: Int): List<String> =
        publicWorlds.hiddenCardTitles(id, upto)
}
