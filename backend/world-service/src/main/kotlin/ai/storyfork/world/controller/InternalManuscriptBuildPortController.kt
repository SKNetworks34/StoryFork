package ai.storyfork.world.controller

import ai.storyfork.world.service.ManuscriptBuildInput
import ai.storyfork.world.service.ManuscriptBuildService
import ai.storyfork.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.world.service.dto.ManuscriptBuildResponse
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

/** Content → ManuscriptBuild 포트(§9.1). */
@RestController
@RequestMapping("/internal/v1/content-port/manuscript-build")
class InternalManuscriptBuildPortController(private val builds: ManuscriptBuildService) {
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

    data class MatchesResponse(val matches: Boolean)
    data class PrepareBody(val request: ManuscriptBuildRequest, val sources: ManuscriptBuildInput)
}
