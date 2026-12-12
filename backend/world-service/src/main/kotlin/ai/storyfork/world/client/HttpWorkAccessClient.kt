package ai.storyfork.world.client

import ai.storyfork.world.client.dto.EpisodeListResponse
import ai.storyfork.world.client.dto.ManuscriptBuildContinueUpdateRequest
import ai.storyfork.world.client.dto.PublishedBuildEpisode
import ai.storyfork.world.client.dto.PublishedEpisodeListResponse
import ai.storyfork.world.client.dto.SampleWorldReservation
import ai.storyfork.world.client.dto.WorkAccessResult
import java.util.UUID
import org.springframework.core.ParameterizedTypeReference
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException

class HttpWorkAccessClient(private val client: RestClient) : WorkAccessClient {
    override fun get(id: String): WorkAccessResult = call {
        client.get().uri("/internal/v1/world-port/works/{id}/access", id)
            .retrieve().body(WorkAccessResult::class.java)!!
    }

    override fun own(id: String, owner: String): WorkAccessResult = call {
        client.get().uri("/internal/v1/world-port/works/{id}/access?memberId={owner}", id, owner)
            .retrieve().body(WorkAccessResult::class.java)!!
    }

    override fun worldStudioId(workId: String): UUID? = call {
        client.get().uri("/internal/v1/world-port/works/{workId}/world-studio-id", workId)
            .retrieve().body(WorldIdBody::class.java)?.worldId
    }

    override fun recordSampleWorldLink(workId: String, worldId: UUID) {
        call {
            client.post().uri("/internal/v1/world-port/works/{workId}/sample-world-link", workId)
                .body(mapOf("worldId" to worldId)).retrieve().toBodilessEntity()
        }
    }

    override fun sampleWorldReservations(): List<SampleWorldReservation> = call {
        client.get().uri("/internal/v1/world-port/sample-world-reservations")
            .retrieve().body(object : ParameterizedTypeReference<List<SampleWorldReservation>>() {})!!
    }

    override fun lastPublishedOfPublicWorks(ids: Collection<String>): Map<String, Int> {
        if (ids.isEmpty()) return emptyMap()
        return call {
            client.get().uri { b ->
                b.path("/internal/v1/world-port/works/last-published")
                ids.forEach { b.queryParam("ids", it) }
                b.build()
            }.retrieve().body(object : ParameterizedTypeReference<Map<String, Int>>() {})!!
        }
    }

    override fun publishedEpisodes(id: String): PublishedEpisodeListResponse = call {
        client.get().uri("/internal/v1/world-port/works/{id}/published-episodes", id)
            .retrieve().body(PublishedEpisodeListResponse::class.java)!!
    }

    override fun list(id: String, owner: String, summary: Boolean): EpisodeListResponse = call {
        client.get().uri("/internal/v1/world-port/works/{id}/episodes?owner={owner}&summary={summary}", id, owner, summary)
            .retrieve().body(EpisodeListResponse::class.java)!!
    }

    override fun existsByCodeAndActiveTrue(code: String): Boolean = call {
        client.get().uri("/internal/v1/world-port/genres/{code}/active", code)
            .retrieve().body(ActiveBody::class.java)!!.active
    }

    override fun episodeIds(workId: String): Map<Int, String> = call {
        client.get().uri("/internal/v1/world-port/works/{workId}/episode-ids", workId)
            .retrieve().body(object : ParameterizedTypeReference<Map<Int, String>>() {})!!
    }

    override fun publishedBuildEpisodes(workId: String): List<PublishedBuildEpisode> = call {
        client.get().uri("/internal/v1/world-port/works/{workId}/published-build-episodes", workId)
            .retrieve().body(object : ParameterizedTypeReference<List<PublishedBuildEpisode>>() {})!!
    }

    override fun replacementContentVersions(workId: String, selected: Map<Int, String>): Map<Int, String> = call {
        client.post().uri("/internal/v1/world-port/works/{workId}/replacement-versions", workId)
            .body(selected).retrieve().body(object : ParameterizedTypeReference<Map<Int, String>>() {})!!
    }

    override fun worksWithCover(workIds: Collection<String>): Set<String> {
        if (workIds.isEmpty()) return emptySet()
        return call {
            client.get().uri { b ->
                b.path("/internal/v1/world-port/works/with-cover")
                workIds.forEach { b.queryParam("ids", it) }
                b.build()
            }.retrieve().body(object : ParameterizedTypeReference<Set<String>>() {})!!
        }
    }

    override fun manuscriptBuildSources(workId: String, owner: String): List<PublishedBuildEpisode> = call {
        client.get().uri("/internal/v1/world-port/works/{workId}/manuscript-build-sources?owner={owner}", workId, owner)
            .retrieve().body(object : ParameterizedTypeReference<List<PublishedBuildEpisode>>() {})!!
    }

    override fun legacySettingRevision(workId: String, owner: String): Int = call {
        client.get().uri("/internal/v1/world-port/works/{workId}/legacy-setting-revision?owner={owner}", workId, owner)
            .retrieve().body(RevisionBody::class.java)!!.revision
    }

    override fun continueManuscriptBuildUpdate(request: ManuscriptBuildContinueUpdateRequest) {
        call {
            client.post().uri("/internal/v1/world-port/manuscript-build/continue-update")
                .body(request).retrieve().toBodilessEntity()
        }
    }

    private data class WorldIdBody(val worldId: UUID?)
    private data class ActiveBody(val active: Boolean)
    private data class RevisionBody(val revision: Int)

    private fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: ResourceAccessException) {
        throw contentPortFailure(e)
    } catch (e: RestClientResponseException) {
        mapStatus(e.statusCode.value(), e.responseBodyAsString)
    }
}
