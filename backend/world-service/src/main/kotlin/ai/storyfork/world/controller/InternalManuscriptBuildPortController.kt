package ai.storyfork.world.controller

import ai.storyfork.world.service.ManuscriptBuildInput
import ai.storyfork.world.service.ManuscriptBuildPrepService
import ai.storyfork.world.service.ManuscriptBuildService
import ai.storyfork.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.world.service.dto.ManuscriptBuildResponse
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

/** Content → ManuscriptBuild 포트(§9.1). */
@RestController
@RequestMapping("/internal/v1/content-port/manuscript-build")
class InternalManuscriptBuildPortController(
    private val builds: ManuscriptBuildService,
    private val prep: ManuscriptBuildPrepService,
) {
    @PostMapping("/{id}/matches")
    fun matches(
        @PathVariable id: String,
        @RequestParam owner: UUID,
        @RequestBody request: ManuscriptBuildRequest,
    ): MatchesResponse = MatchesResponse(builds.matches(id, owner, request))

    @GetMapping("/{id}/status")
    fun status(@PathVariable id: UUID, @RequestParam owner: UUID): ManuscriptBuildResponse? =
        builds.status(id, owner)

    @PostMapping("/require-enabled")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun requireEnabled() = builds.requireEnabled()

    @PostMapping("/{id}/fail-queued")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun failQueued(@PathVariable id: UUID, @RequestParam owner: UUID, @RequestParam code: String) {
        builds.failQueued(id, owner, code)
    }

    @PostMapping("/{id}/prepare")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun prepare(
        @PathVariable id: UUID,
        @RequestParam workId: String,
        @RequestParam owner: UUID,
        @RequestBody body: PrepareBody,
    ) {
        builds.prepare(id, workId, owner, body.request, body.sources)
    }

    @PostMapping("/{id}/prepare-update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun prepareUpdate(
        @PathVariable id: UUID,
        @RequestParam workId: String,
        @RequestParam owner: UUID,
        @RequestBody body: PrepareBody,
    ) {
        builds.prepareUpdate(id, workId, owner, body.request, body.sources)
    }

    @GetMapping("/world-prep")
    fun worldPrep(@RequestParam work: String, @RequestParam world: UUID): ManuscriptBuildPrepService.WorldPrep =
        prep.worldPrep(work, world)

    @GetMapping("/{id}/prep-snapshot")
    fun prepSnapshot(
        @PathVariable id: String,
        @RequestParam work: String,
        @RequestParam owner: String,
    ): ManuscriptBuildPrepService.PrepSnapshot? = prep.snapshot(id, work, owner)

    @PostMapping("/{id}/requeue")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun requeue(@PathVariable id: String) {
        if (!prep.requeue(id)) throw ai.storyfork.world._common.exception.ContentFailure(409, "스냅샷의 실행 상태를 확인해 주세요.")
    }

    @GetMapping("/request-key")
    fun requestKey(@RequestParam work: String, @RequestParam key: String): ExistsResponse =
        ExistsResponse(prep.requestKeyExists(work, key))

    @GetMapping("/prep-jobs")
    fun prepJobs(
        @RequestParam(required = false) status: List<String>?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ManuscriptBuildPrepService.PrepJobPage = prep.prepJobs(status, page, size)

    @PostMapping("/load-review")
    fun loadReview(@RequestBody body: LoadReviewBody): RequiredResponse =
        RequiredResponse(prep.requiresLoadReview(body.workWorldStudioId, body.failed))

    data class MatchesResponse(val matches: Boolean)
    data class PrepareBody(val request: ManuscriptBuildRequest, val sources: ManuscriptBuildInput)
    data class ExistsResponse(val exists: Boolean)
    data class RequiredResponse(val required: Boolean)
    data class LoadReviewBody(val workWorldStudioId: UUID?, val failed: List<ManuscriptBuildPrepService.FailedJob>)
}
