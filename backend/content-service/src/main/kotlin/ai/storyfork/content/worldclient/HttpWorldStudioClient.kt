package ai.storyfork.content.worldclient

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.InitialWorldAnalysisRequest
import ai.storyfork.content.world.service.dto.InitialWorldAnalysisResponse
import ai.storyfork.content.world.service.dto.InitialWorldApplicationRequest
import ai.storyfork.content.world.service.dto.InitialWorldApplicationResponse
import ai.storyfork.content.world.service.dto.InitialWorldDecisionRecord
import ai.storyfork.content.world.service.dto.InitialWorldDecisionRequest
import ai.storyfork.content.world.service.dto.InitialWorldStoredCandidate
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.PublicationRequest
import ai.storyfork.content.world.service.dto.PublicationResponse
import ai.storyfork.content.world.service.dto.SaveWorldRequest
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.service.dto.WorldStudioSummaryResponse
import java.util.UUID
import org.springframework.core.ParameterizedTypeReference
import org.springframework.web.client.RestClient

/** Content → World content-port WorldStudio 포트. */
class HttpWorldStudioClient(
    private val client: RestClient,
    private val longClient: RestClient,
    private val analyzeClient: RestClient = longClient,
) : WorldStudioClient {
    /** 포트는 없으면 404. 인터페이스는 Local과 같이 null. */
    override fun ownerSubject(id: UUID): UUID? =
        try {
            callWorld {
                client.get().uri("/internal/v1/content-port/world-studios/{id}/owner-subject", id)
                    .retrieve().body(OwnerSubjectBody::class.java)?.ownerSubject
            }
        } catch (e: ContentFailure) {
            if (e.status == 404) null else throw e
        }

    override fun worldCounts(): Map<String, Int> =
        callWorld {
            client.get().uri("/internal/v1/content-port/genre-world-counts")
                .retrieve().body(object : ParameterizedTypeReference<Map<String, Int>>() {})!!
        }

    override fun list(subject: UUID): List<WorldStudioSummaryResponse> =
        callWorld {
            client.get().uri("/internal/v1/content-port/world-studios?subject={subject}", subject)
                .retrieve().body(object : ParameterizedTypeReference<List<WorldStudioSummaryResponse>>() {})!!
        }

    override fun create(subject: UUID, request: CreateWorldRequest): WorldDraftResponse =
        callWorld {
            client.post().uri("/internal/v1/content-port/world-studios?subject={subject}", subject)
                .body(request).retrieve().body(WorldDraftResponse::class.java)!!
        }

    override fun edit(worldId: UUID, subject: UUID, request: EditWorldDraftRequest, summary: Boolean): WorldDraftResponse =
        callWorld {
            client.put()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/draft?subject={subject}&summary={summary}",
                    worldId, subject, summary,
                )
                .body(request).retrieve().body(WorldDraftResponse::class.java)!!
        }

    override fun delete(worldId: UUID, subject: UUID, linked: Boolean) {
        callWorld {
            client.delete()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}?subject={subject}&linked={linked}",
                    worldId, subject, linked,
                )
                .retrieve().toBodilessEntity()
        }
    }

    override fun hasCard(worldId: UUID, subject: UUID, cardId: UUID): Boolean =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/cards/{cardId}/exists?subject={subject}",
                    worldId, cardId, subject,
                )
                .retrieve().body(ExistsBody::class.java)!!.exists
        }

    override fun draft(
        worldId: UUID,
        subject: UUID,
        episode: Int?,
        allowIncomplete: Boolean,
        summary: Boolean,
    ): WorldDraftResponse =
        callWorld {
            longClient.get().uri { b ->
                b.path("/internal/v1/content-port/world-studios/{id}/draft")
                b.queryParam("subject", subject)
                if (episode != null) b.queryParam("episode", episode)
                b.queryParam("allowIncomplete", allowIncomplete)
                b.queryParam("summary", summary)
                b.build(worldId)
            }.retrieve().body(WorldDraftResponse::class.java)!!
        }

    override fun save(worldId: UUID, subject: UUID, request: SaveWorldRequest): WorldRevisionResponse =
        callWorld {
            client.post()
                .uri("/internal/v1/content-port/world-studios/{id}/save?subject={subject}", worldId, subject)
                .body(request).retrieve().body(WorldRevisionResponse::class.java)!!
        }

    override fun publication(worldId: UUID, subject: UUID, request: PublicationRequest): PublicationResponse =
        callWorld {
            client.put()
                .uri("/internal/v1/content-port/world-studios/{id}/publication?subject={subject}", worldId, subject)
                .body(request).retrieve().body(PublicationResponse::class.java)!!
        }

    override fun revisionSummaries(worldId: UUID, subject: UUID): List<WorldRevisionSummaryResponse> =
        callWorld {
            client.get()
                .uri("/internal/v1/content-port/world-studios/{id}/revisions?subject={subject}", worldId, subject)
                .retrieve().body(object : ParameterizedTypeReference<List<WorldRevisionSummaryResponse>>() {})!!
        }

    override fun revision(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionResponse =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/revisions/{revisionId}?subject={subject}",
                    worldId, revisionId, subject,
                )
                .retrieve().body(WorldRevisionResponse::class.java)!!
        }

    override fun revisionSummary(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionSummaryResponse =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/revisions/{revisionId}/summary?subject={subject}",
                    worldId, revisionId, subject,
                )
                .retrieve().body(WorldRevisionSummaryResponse::class.java)!!
        }

    override fun read(worldId: UUID, subject: UUID, size: String?): WorldCoverImage =
        callWorld {
            client.get().uri { b ->
                b.path("/internal/v1/content-port/world-studios/{id}/cover")
                b.queryParam("subject", subject)
                if (size != null) b.queryParam("size", size)
                b.build(worldId)
            }.retrieve().body(WorldCoverImage::class.java)!!
        }

    override fun storageItems(owner: UUID): List<StorageItem> =
        callWorld {
            client.get().uri("/internal/v1/content-port/storage-items?owner={owner}", owner)
                .retrieve().body(object : ParameterizedTypeReference<List<StorageItem>>() {})!!
        }

    override fun analyzeInitialWorld(worldId: UUID, subject: UUID, request: InitialWorldAnalysisRequest): InitialWorldAnalysisRead =
        callWorld {
            analyzeClient.post()
                .uri("/internal/v1/content-port/world-studios/{id}/analyses?subject={subject}", worldId, subject)
                .body(request).retrieve().body(InitialWorldAnalysisRead::class.java)!!
        }

    override fun listInitialWorldAnalyses(worldId: UUID, subject: UUID): List<InitialWorldAnalysisResponse> =
        callWorld {
            client.get()
                .uri("/internal/v1/content-port/world-studios/{id}/analyses?subject={subject}", worldId, subject)
                .retrieve().body(object : ParameterizedTypeReference<List<InitialWorldAnalysisResponse>>() {})!!
        }

    override fun getInitialWorldAnalysis(worldId: UUID, subject: UUID, analysisId: UUID): InitialWorldAnalysisRead =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}?subject={subject}",
                    worldId, analysisId, subject,
                )
                .retrieve().body(InitialWorldAnalysisRead::class.java)!!
        }

    override fun initialWorldAnalysisCandidates(worldId: UUID, subject: UUID, analysisId: UUID): List<InitialWorldStoredCandidate> =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/candidates?subject={subject}",
                    worldId, analysisId, subject,
                )
                .retrieve().body(object : ParameterizedTypeReference<List<InitialWorldStoredCandidate>>() {})!!
        }

    override fun decideInitialWorldCandidate(
        worldId: UUID,
        subject: UUID,
        analysisId: UUID,
        candidateId: UUID,
        request: InitialWorldDecisionRequest,
    ): InitialWorldDecisionRecord =
        callWorld {
            client.post()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/candidates/{candidateId}/decisions?subject={subject}",
                    worldId, analysisId, candidateId, subject,
                )
                .body(request).retrieve().body(InitialWorldDecisionRecord::class.java)!!
        }

    override fun applyInitialWorldAnalysis(
        worldId: UUID,
        subject: UUID,
        analysisId: UUID,
        request: InitialWorldApplicationRequest,
    ): InitialWorldApplicationResponse =
        callWorld {
            client.post()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/applications?subject={subject}",
                    worldId, analysisId, subject,
                )
                .body(request).retrieve().body(InitialWorldApplicationResponse::class.java)!!
        }

    override fun getInitialWorldApplication(
        worldId: UUID,
        subject: UUID,
        analysisId: UUID,
        applicationId: UUID,
    ): InitialWorldApplicationResponse =
        callWorld {
            client.get()
                .uri(
                    "/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/applications/{applicationId}?subject={subject}",
                    worldId, analysisId, applicationId, subject,
                )
                .retrieve().body(InitialWorldApplicationResponse::class.java)!!
        }

    override fun rememberSampleManualChoice(worldId: UUID) {
        callWorld {
            client.post().uri("/internal/v1/content-port/world-studios/{id}/sample-manual-choice", worldId)
                .retrieve().toBodilessEntity()
        }
    }

    private data class OwnerSubjectBody(val ownerSubject: UUID)
    private data class ExistsBody(val exists: Boolean)
}
