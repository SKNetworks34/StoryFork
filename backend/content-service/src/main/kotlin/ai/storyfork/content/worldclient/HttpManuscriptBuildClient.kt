package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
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

    private data class MatchesBody(val matches: Boolean)
    private data class PrepareBody(val request: ManuscriptBuildRequest, val sources: ManuscriptBuildInput)
}
