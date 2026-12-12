package ai.storyfork.content.worldclient

import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.PublicationRequest
import ai.storyfork.content.world.service.dto.PublicationResponse
import ai.storyfork.content.world.service.dto.SaveWorldRequest
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.service.dto.InitialWorldAnalysisRequest
import ai.storyfork.content.world.service.dto.InitialWorldAnalysisResponse
import ai.storyfork.content.world.service.dto.InitialWorldApplicationRequest
import ai.storyfork.content.world.service.dto.InitialWorldApplicationResponse
import ai.storyfork.content.world.service.dto.InitialWorldDecisionRecord
import ai.storyfork.content.world.service.dto.InitialWorldDecisionRequest
import ai.storyfork.content.world.service.dto.InitialWorldStoredCandidate
import ai.storyfork.content.world.service.dto.WorldStudioSummaryResponse
import java.util.UUID

/**
 * Content가 WorldStudio·표지에 쓰는 포트다. 구현은 world-service HTTP(content-port).
 * 원고 구축은 [ManuscriptBuildClient]다(WorkWorldService 생성자 순환 방지).
 */
interface WorldStudioClient {
    /** 지우지 않은 세계관의 소유자. 없거나 삭제됐으면 null. */
    fun ownerSubject(id: UUID): UUID?
    /** 장르 코드 → 지우지 않은 세계관 수. */
    fun worldCounts(): Map<String, Int>
    fun list(subject: UUID): List<WorldStudioSummaryResponse>
    fun create(subject: UUID, request: CreateWorldRequest): WorldDraftResponse
    fun edit(worldId: UUID, subject: UUID, request: EditWorldDraftRequest, summary: Boolean = false): WorldDraftResponse
    fun delete(worldId: UUID, subject: UUID, linked: Boolean)
    fun hasCard(worldId: UUID, subject: UUID, cardId: UUID): Boolean
    fun draft(
        worldId: UUID,
        subject: UUID,
        episode: Int? = null,
        allowIncomplete: Boolean = false,
        summary: Boolean = false,
    ): WorldDraftResponse
    fun save(worldId: UUID, subject: UUID, request: SaveWorldRequest): WorldRevisionResponse
    fun publication(worldId: UUID, subject: UUID, request: PublicationRequest): PublicationResponse
    fun revisionSummaries(worldId: UUID, subject: UUID): List<WorldRevisionSummaryResponse>
    fun revision(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionResponse
    fun revisionSummary(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionSummaryResponse
    fun read(worldId: UUID, subject: UUID, size: String? = null): WorldCoverImage
    /** 설정 카드 초안 용량 집계(§4 StorageUsage). */
    fun storageItems(owner: UUID): List<StorageItem>
    fun analyzeInitialWorld(worldId: UUID, subject: UUID, request: InitialWorldAnalysisRequest): InitialWorldAnalysisRead
    fun listInitialWorldAnalyses(worldId: UUID, subject: UUID): List<InitialWorldAnalysisResponse>
    fun getInitialWorldAnalysis(worldId: UUID, subject: UUID, analysisId: UUID): InitialWorldAnalysisRead
    fun initialWorldAnalysisCandidates(worldId: UUID, subject: UUID, analysisId: UUID): List<InitialWorldStoredCandidate>
    fun decideInitialWorldCandidate(
        worldId: UUID, subject: UUID, analysisId: UUID, candidateId: UUID, request: InitialWorldDecisionRequest,
    ): InitialWorldDecisionRecord
    fun applyInitialWorldAnalysis(
        worldId: UUID, subject: UUID, analysisId: UUID, request: InitialWorldApplicationRequest,
    ): InitialWorldApplicationResponse
    fun getInitialWorldApplication(
        worldId: UUID, subject: UUID, analysisId: UUID, applicationId: UUID,
    ): InitialWorldApplicationResponse
    fun rememberSampleManualChoice(worldId: UUID)
}
