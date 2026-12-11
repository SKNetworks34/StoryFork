package ai.storyfork.world.controller

import ai.storyfork.world.service.InitialWorldAnalysisRead
import ai.storyfork.world.service.InitialWorldAnalysisService
import ai.storyfork.world.service.InitialWorldApplicationService
import ai.storyfork.world.service.SampleWorldLinker
import ai.storyfork.world.service.WorldCoverService
import ai.storyfork.world.service.WorldStudioService
import ai.storyfork.world.service.dto.CreateWorldRequest
import ai.storyfork.world.service.dto.InitialWorldAnalysisRequest
import ai.storyfork.world.service.dto.InitialWorldAnalysisResponse
import ai.storyfork.world.service.dto.InitialWorldApplicationRequest
import ai.storyfork.world.service.dto.InitialWorldApplicationResponse
import ai.storyfork.world.service.dto.InitialWorldDecisionRecord
import ai.storyfork.world.service.dto.InitialWorldDecisionRequest
import ai.storyfork.world.service.dto.InitialWorldStoredCandidate
import ai.storyfork.world.service.dto.EditWorldDraftRequest
import ai.storyfork.world.service.dto.PublicationRequest
import ai.storyfork.world.service.dto.PublicationResponse
import ai.storyfork.world.service.dto.SaveWorldRequest
import ai.storyfork.world.service.dto.WorldCoverImage
import ai.storyfork.world.service.dto.WorldDraftResponse
import ai.storyfork.world.service.dto.WorldRevisionResponse
import ai.storyfork.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.world.service.dto.WorldStudioSummaryResponse
import ai.storyfork.world.storage.dto.StorageItem
import ai.storyfork.world.studio.repository.SettingCardDraftRepository
import ai.storyfork.world.studio.repository.StudioWorldRepository
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

/** Content → WorldStudio 포트(§9.1). `X-Content-Service-Token` 체인. */
@RestController
class InternalWorldStudioPortController(
    private val studio: WorldStudioService,
    private val studios: StudioWorldRepository,
    private val covers: WorldCoverService,
    private val cardDrafts: SettingCardDraftRepository,
    private val analyses: InitialWorldAnalysisService,
    private val applications: InitialWorldApplicationService,
    private val sampleLinker: SampleWorldLinker,
) {
    @GetMapping("/internal/v1/content-port/world-studios/{id}/owner-subject")
    fun ownerSubject(@PathVariable id: UUID): OwnerSubjectResponse {
        val owner = studios.findById(id).orElse(null)?.takeIf { it.deletedAt == null }?.ownerSubject
            ?: throw ai.storyfork.world.domain.WorldNotFound()
        return OwnerSubjectResponse(owner)
    }

    @GetMapping("/internal/v1/content-port/genre-world-counts")
    fun worldCounts(): Map<String, Int> =
        studios.worldCounts().associate { it[0] as String to (it[1] as Number).toInt() }

    @GetMapping("/internal/v1/content-port/world-studios")
    fun list(@RequestParam subject: UUID): List<WorldStudioSummaryResponse> = studio.list(subject)

    @PostMapping("/internal/v1/content-port/world-studios")
    fun create(@RequestParam subject: UUID, @RequestBody request: CreateWorldRequest): WorldDraftResponse =
        studio.create(subject, request)

    @PutMapping("/internal/v1/content-port/world-studios/{id}/draft")
    fun edit(
        @PathVariable id: UUID,
        @RequestParam subject: UUID,
        @RequestParam(defaultValue = "false") summary: Boolean,
        @RequestBody request: EditWorldDraftRequest,
    ): WorldDraftResponse = studio.edit(id, subject, request, summary)

    @DeleteMapping("/internal/v1/content-port/world-studios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: UUID, @RequestParam subject: UUID, @RequestParam linked: Boolean) {
        studio.delete(id, subject, linked)
    }

    @GetMapping("/internal/v1/content-port/world-studios/{id}/cards/{cardId}/exists")
    fun hasCard(@PathVariable id: UUID, @PathVariable cardId: UUID, @RequestParam subject: UUID): ExistsResponse =
        ExistsResponse(studio.hasCard(id, subject, cardId))

    @GetMapping("/internal/v1/content-port/world-studios/{id}/draft")
    fun draft(
        @PathVariable id: UUID,
        @RequestParam subject: UUID,
        @RequestParam(required = false) episode: Int?,
        @RequestParam(defaultValue = "false") allowIncomplete: Boolean,
        @RequestParam(defaultValue = "false") summary: Boolean,
    ): WorldDraftResponse = studio.draft(id, subject, episode, allowIncomplete, summary)

    @PostMapping("/internal/v1/content-port/world-studios/{id}/save")
    fun save(@PathVariable id: UUID, @RequestParam subject: UUID, @RequestBody request: SaveWorldRequest): WorldRevisionResponse =
        studio.save(id, subject, request)

    @PutMapping("/internal/v1/content-port/world-studios/{id}/publication")
    fun publication(
        @PathVariable id: UUID,
        @RequestParam subject: UUID,
        @RequestBody request: PublicationRequest,
    ): PublicationResponse = studio.publication(id, subject, request)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/revisions")
    fun revisionSummaries(@PathVariable id: UUID, @RequestParam subject: UUID): List<WorldRevisionSummaryResponse> =
        studio.revisionSummaries(id, subject)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/revisions/{revisionId}")
    fun revision(
        @PathVariable id: UUID,
        @PathVariable revisionId: UUID,
        @RequestParam subject: UUID,
    ): WorldRevisionResponse = studio.revision(id, subject, revisionId)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/revisions/{revisionId}/summary")
    fun revisionSummary(
        @PathVariable id: UUID,
        @PathVariable revisionId: UUID,
        @RequestParam subject: UUID,
    ): WorldRevisionSummaryResponse = studio.revisionSummary(id, subject, revisionId)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/cover")
    fun read(
        @PathVariable id: UUID,
        @RequestParam(required = false) subject: UUID?,
        @RequestParam(required = false) size: String?,
    ): WorldCoverImage = covers.read(id, requireNotNull(subject), size)

    @GetMapping("/internal/v1/content-port/storage-items")
    fun storageItems(@RequestParam owner: UUID): List<StorageItem> = cardDrafts.storageItems(owner)

    @PostMapping("/internal/v1/content-port/world-studios/{id}/analyses")
    fun analyzeInitialWorld(
        @PathVariable id: UUID,
        @RequestParam subject: UUID,
        @RequestBody request: InitialWorldAnalysisRequest,
    ): InitialWorldAnalysisRead = analyses.analyze(id, subject, request)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/analyses")
    fun listInitialWorldAnalyses(@PathVariable id: UUID, @RequestParam subject: UUID): List<InitialWorldAnalysisResponse> =
        analyses.list(id, subject)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}")
    fun getInitialWorldAnalysis(
        @PathVariable id: UUID,
        @PathVariable analysisId: UUID,
        @RequestParam subject: UUID,
    ): InitialWorldAnalysisRead = analyses.get(id, subject, analysisId)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/candidates")
    fun initialWorldAnalysisCandidates(
        @PathVariable id: UUID,
        @PathVariable analysisId: UUID,
        @RequestParam subject: UUID,
    ): List<InitialWorldStoredCandidate> = analyses.candidates(id, subject, analysisId)

    @PostMapping("/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/candidates/{candidateId}/decisions")
    fun decideInitialWorldCandidate(
        @PathVariable id: UUID,
        @PathVariable analysisId: UUID,
        @PathVariable candidateId: UUID,
        @RequestParam subject: UUID,
        @RequestBody request: InitialWorldDecisionRequest,
    ): InitialWorldDecisionRecord = analyses.decide(id, subject, analysisId, candidateId, request)

    @PostMapping("/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/applications")
    fun applyInitialWorldAnalysis(
        @PathVariable id: UUID,
        @PathVariable analysisId: UUID,
        @RequestParam subject: UUID,
        @RequestBody request: InitialWorldApplicationRequest,
    ): InitialWorldApplicationResponse = applications.apply(id, subject, analysisId, request)

    @GetMapping("/internal/v1/content-port/world-studios/{id}/analyses/{analysisId}/applications/{applicationId}")
    fun getInitialWorldApplication(
        @PathVariable id: UUID,
        @PathVariable analysisId: UUID,
        @PathVariable applicationId: UUID,
        @RequestParam subject: UUID,
    ): InitialWorldApplicationResponse = applications.get(id, subject, analysisId, applicationId)

    @PostMapping("/internal/v1/content-port/world-studios/{id}/sample-manual-choice")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun rememberSampleManualChoice(@PathVariable id: UUID) {
        sampleLinker.rememberManualChoice(id)
    }

    data class OwnerSubjectResponse(val ownerSubject: UUID)
    data class ExistsResponse(val exists: Boolean)
}
