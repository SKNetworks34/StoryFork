package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.util.UUID
import org.springframework.web.client.RestClient

/** Content → World content-port manuscript-build 포트. */
class HttpManuscriptBuildClient(private val client: RestClient) : ManuscriptBuildClient {
    override fun matches(id: String, owner: UUID, request: ManuscriptBuildRequest): Boolean =
        callWorld {
            client.post()
                .uri("/internal/v1/content-port/manuscript-build/{id}/matches?owner={owner}", id, owner)
                .body(request).retrieve().body(MatchesBody::class.java)!!.matches
        }

    override fun status(id: UUID, owner: UUID): ManuscriptBuildResponse? =
        callWorld {
            client.get()
                .uri("/internal/v1/content-port/manuscript-build/{id}/status?owner={owner}", id, owner)
                .retrieve().body(ManuscriptBuildResponse::class.java)
        }

    override fun requireEnabled() {
        callWorld {
            client.post().uri("/internal/v1/content-port/manuscript-build/require-enabled")
                .retrieve().toBodilessEntity()
        }
    }

    override fun failQueued(id: UUID, owner: UUID, code: String) {
        callWorld {
            client.post()
                .uri(
                    "/internal/v1/content-port/manuscript-build/{id}/fail-queued?owner={owner}&code={code}",
                    id, owner, code,
                )
                .retrieve().toBodilessEntity()
        }
    }

    override fun prepare(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput) {
        callWorld {
            client.post()
                .uri(
                    "/internal/v1/content-port/manuscript-build/{id}/prepare?workId={workId}&owner={owner}",
                    id, workId, owner,
                )
                .body(PrepareBody(request, sources)).retrieve().toBodilessEntity()
        }
    }

    override fun prepareUpdate(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput) {
        callWorld {
            client.post()
                .uri(
                    "/internal/v1/content-port/manuscript-build/{id}/prepare-update?workId={workId}&owner={owner}",
                    id, workId, owner,
                )
                .body(PrepareBody(request, sources)).retrieve().toBodilessEntity()
        }
    }

    override fun worldPrep(work: String, world: UUID): WorldPrepStatus =
        callWorld {
            val body = client.get()
                .uri("/internal/v1/content-port/manuscript-build/world-prep?work={work}&world={world}", work, world)
                .retrieve().body(WorldPrepBody::class.java)!!
            WorldPrepStatus(
                open = body.open,
                reflectedVersions = body.reflectedVersions.map { ManuscriptBuildVersion(it.number, it.versionId) }.toSet(),
                failedUpdateVersions = body.failedUpdateVersions.map { ManuscriptBuildVersion(it.number, it.versionId) }.toSet(),
            )
        }

    override fun prepSnapshot(id: String, work: String, owner: String): PrepSnapshot? =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/manuscript-build/{id}/prep-snapshot?work={work}&owner={owner}",
                    id, work, owner,
                )
                .retrieve().body(PrepSnapshotBody::class.java)
                ?.let {
                    PrepSnapshot(
                        versions = it.versions.map { v -> ManuscriptBuildVersion(v.number, v.versionId) },
                        status = it.status,
                        expiredLease = it.expiredLease,
                        done = it.done,
                        failedEpisodes = it.failedEpisodes,
                        failureCode = it.failureCode,
                    )
                }
        }

    override fun frozenVersions(id: String, work: String, owner: String): List<ManuscriptBuildVersion> =
        prepSnapshot(id, work, owner)?.versions.orEmpty()

    override fun hasExpiredLease(id: String, work: String, owner: String): Boolean =
        prepSnapshot(id, work, owner)?.expiredLease ?: false

    override fun requeueSnapshot(id: String): Boolean =
        try {
            callWorld {
                client.post().uri("/internal/v1/content-port/manuscript-build/{id}/requeue", id)
                    .retrieve().toBodilessEntity()
            }
            true
        } catch (e: ai.storyfork.content._common.exception.ContentFailure) {
            if (e.status == 409) false else throw e
        }

    override fun requestKeyExists(work: String, key: String): Boolean =
        callWorld {
            client.get()
                .uri("/internal/v1/content-port/manuscript-build/request-key?work={work}&key={key}", work, key)
                .retrieve().body(ExistsBody::class.java)!!.exists
        }

    override fun prepJobIds(statuses: Collection<String>?, page: Int, size: Int): PrepJobPage =
        callWorld {
            client.get().uri { b ->
                b.path("/internal/v1/content-port/manuscript-build/prep-jobs")
                statuses.orEmpty().forEach { b.queryParam("status", it) }
                b.queryParam("page", page)
                b.queryParam("size", size)
                b.build()
            }.retrieve().body(PrepJobPage::class.java)!!
        }

    override fun requiresLoadReview(workWorldStudioId: UUID?, failed: List<FailedPrepJob>): Boolean =
        callWorld {
            client.post().uri("/internal/v1/content-port/manuscript-build/load-review")
                .body(LoadReviewBody(workWorldStudioId, failed)).retrieve().body(RequiredBody::class.java)!!.required
        }

    private data class MatchesBody(val matches: Boolean)
    private data class PrepareBody(val request: ManuscriptBuildRequest, val sources: ManuscriptBuildInput)
    private data class VersionBody(val number: Int, val versionId: String?)
    private data class WorldPrepBody(
        val open: Boolean,
        val reflectedVersions: List<VersionBody>,
        val failedUpdateVersions: List<VersionBody>,
    )
    private data class PrepSnapshotBody(
        val versions: List<VersionBody>,
        val status: String,
        val expiredLease: Boolean,
        val done: Int = 0,
        val failedEpisodes: List<Int> = emptyList(),
        val failureCode: String? = null,
    )
    private data class ExistsBody(val exists: Boolean)
    private data class RequiredBody(val required: Boolean)
    private data class LoadReviewBody(val workWorldStudioId: UUID?, val failed: List<FailedPrepJob>)
}
