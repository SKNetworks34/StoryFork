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
import org.springframework.core.ParameterizedTypeReference
import org.springframework.web.client.RestClient

/** Content → World content-port 공개·독자 포트. */
class HttpPublicWorldClient(
    private val client: RestClient,
    private val longClient: RestClient,
) : PublicWorldClient {
    override fun searchEntries(): List<PublicWorldSearchEntry> =
        callWorld {
            client.get().uri("/internal/v1/content-port/public-worlds/search-entries")
                .retrieve().body(object : ParameterizedTypeReference<List<PublicWorldSearchEntry>>() {})!!
        }

    override fun list(genre: String?, q: String?, page: String?, size: String?, withRelations: Boolean): PublicWorldPageResponse =
        callWorld {
            client.get().uri { b ->
                b.path("/internal/v1/content-port/public-worlds")
                // 값은 URI 변수로만 넘긴다 — 문자열에 이어 붙이면 '{name}'·'+'가 템플릿/비엄격 인코딩으로 깨진다.
                if (genre != null) b.queryParam("genre", "{genre}")
                if (q != null) b.queryParam("q", "{q}")
                if (page != null) b.queryParam("page", "{page}")
                if (size != null) b.queryParam("size", "{size}")
                b.queryParam("withRelations", "{withRelations}")
                b.build(buildMap {
                    if (genre != null) put("genre", genre)
                    if (q != null) put("q", q)
                    if (page != null) put("page", page)
                    if (size != null) put("size", size)
                    put("withRelations", withRelations)
                })
            }.retrieve().body(PublicWorldPageResponse::class.java)!!
        }

    override fun cards(q: String?, page: String?, size: String?): PublicWorldCardSearchResponse =
        callWorld {
            client.get().uri { b ->
                b.path("/internal/v1/content-port/public-worlds/cards")
                if (q != null) b.queryParam("q", "{q}")
                if (page != null) b.queryParam("page", "{page}")
                if (size != null) b.queryParam("size", "{size}")
                b.build(buildMap {
                    if (q != null) put("q", q)
                    if (page != null) put("page", page)
                    if (size != null) put("size", size)
                })
            }.retrieve().body(PublicWorldCardSearchResponse::class.java)!!
        }

    override fun detail(id: UUID, withRelations: Boolean): PublicWorldResponse =
        callWorld {
            longClient.get()
                .uri("/internal/v1/content-port/public-worlds/{id}?withRelations={withRelations}", id, withRelations)
                .retrieve().body(PublicWorldResponse::class.java)!!
        }

    override fun readerCards(workId: String, worldId: UUID, upto: Int, withRelations: Boolean): ReaderWorldCardsResponse =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/works/{workId}/reader-cards?worldId={worldId}&upto={upto}&withRelations={withRelations}",
                    workId, worldId, upto, withRelations,
                )
                .retrieve().body(ReaderWorldCardsResponse::class.java)!!
        }

    override fun readerCardList(workId: String, worldId: UUID, upto: Int): ReaderWorldCardListResponse =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/works/{workId}/reader-card-list?worldId={worldId}&upto={upto}",
                    workId, worldId, upto,
                )
                .retrieve().body(ReaderWorldCardListResponse::class.java)!!
        }

    override fun readerRelationships(worldId: UUID, upto: Int, card: UUID): PublicWorldRelationshipsResponse =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/public-worlds/{id}/relationships?upto={upto}&card={card}",
                    worldId, upto, card,
                )
                .retrieve().body(PublicWorldRelationshipsResponse::class.java)!!
        }

    override fun inheritedWorld(workId: String, worldId: UUID, upto: Int): InheritedWorldResponse =
        callWorld {
            longClient.get()
                .uri(
                    "/internal/v1/content-port/works/{workId}/inherited-world?worldId={worldId}&upto={upto}",
                    workId, worldId, upto,
                )
                .retrieve().body(InheritedWorldResponse::class.java)!!
        }

    override fun inheritedSource(workId: String, worldId: UUID, upto: Int): InheritedSource? =
        callWorld {
            longClient.get()
                .uri(
                    "/internal/v1/content-port/works/{workId}/inherited-source?worldId={worldId}&upto={upto}",
                    workId, worldId, upto,
                )
                .retrieve().body(InheritedSource::class.java)
        }

    override fun readerCardImage(worldId: UUID, upto: Int, imageId: UUID): WorldCoverImage =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/public-worlds/{id}/card-images/{imageId}?upto={upto}",
                    worldId, imageId, upto,
                )
                .retrieve().body(WorldCoverImage::class.java)!!
        }

    override fun hiddenCardTitles(worldId: UUID, upto: Int): List<String> =
        callWorld {
            client.get()
                .uri("/internal/v1/content-port/world-studios/{id}/hidden-card-titles?upto={upto}", worldId, upto)
                .retrieve().body(object : ParameterizedTypeReference<List<String>>() {})!!
        }
}
