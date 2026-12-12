package ai.storyfork.content.world.controller

import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.preprocessing.ManuscriptBuildFinished
import ai.storyfork.content.preprocessing.service.PreprocessingService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.work.service.dto.WorkWorldLinkResponse
import ai.storyfork.content.world.client.EventClient
import ai.storyfork.content.world.client.WorkAccessClient
import ai.storyfork.content.world.client.WorkLinkClient
import ai.storyfork.content.world.client.dto.ContentEventRequest
import ai.storyfork.content.world.client.dto.ContentEventResponse
import ai.storyfork.content.world.client.dto.PublishedBuildEpisode
import ai.storyfork.content.world.client.dto.SampleWorldReservation
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

/**
 * World → Content 포트의 내부 HTTP. Local 위임을 그대로 호출한다.
 * `X-World-Service-Token` 체인 전용이며 공개 nginx에 등록하지 않는다.
 */
@RestController
@RequestMapping("/internal/v1/world-port")
class WorldPortController(
    private val links: WorkLinkClient,
    private val access: WorkAccessClient,
    private val events: EventClient,
    private val preprocessing: PreprocessingService,
) {
    @PostMapping("/works/{workId}/world-link")
    fun link(
        @PathVariable workId: String,
        @RequestParam owner: String,
        @RequestBody body: WorldLinkBody,
    ): WorkWorldLinkResponse = links.link(workId, owner, body.worldId)

    @GetMapping("/works/{workId}/world-link")
    fun linkedWorldId(@PathVariable workId: String, @RequestParam owner: String): WorldStudioIdResponse =
        WorldStudioIdResponse(links.linkedWorldId(workId, owner))

    @GetMapping("/world-links")
    fun linkedWorkIds(@RequestParam worldIds: List<UUID>): Map<UUID, String> = links.linkedWorkIds(worldIds)

    @GetMapping("/works/{id}/access")
    fun access(
        @PathVariable id: String,
        @RequestParam(required = false) memberId: String?,
    ): WorkAccessResult = if (memberId == null) access.get(id) else access.own(id, memberId)

    @GetMapping("/works/{workId}/world-studio-id")
    fun worldStudioId(@PathVariable workId: String): WorldStudioIdResponse =
        WorldStudioIdResponse(access.worldStudioId(workId))

    @PostMapping("/works/{workId}/sample-world-link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun recordSampleWorldLink(@PathVariable workId: String, @RequestBody body: WorldLinkBody) {
        access.recordSampleWorldLink(workId, requireNotNull(body.worldId))
    }

    @GetMapping("/sample-world-reservations")
    fun sampleWorldReservations(): List<SampleWorldReservation> = access.sampleWorldReservations()

    @GetMapping("/works/last-published")
    fun lastPublishedOfPublicWorks(@RequestParam ids: List<String>): Map<String, Int> =
        access.lastPublishedOfPublicWorks(ids)

    @GetMapping("/works/{id}/published-episodes")
    fun publishedEpisodes(@PathVariable id: String): PublishedEpisodeListResponse =
        access.publishedEpisodes(id)

    @GetMapping("/works/{id}/episodes")
    fun list(
        @PathVariable id: String,
        @RequestParam owner: String,
        @RequestParam(defaultValue = "false") summary: Boolean,
    ): EpisodeListResponse = access.list(id, owner, summary)

    @GetMapping("/genres/{code}/active")
    fun existsByCodeAndActiveTrue(@PathVariable code: String): ActiveGenreResponse =
        ActiveGenreResponse(access.existsByCodeAndActiveTrue(code))

    @GetMapping("/works/{workId}/episode-ids")
    fun episodeIds(@PathVariable workId: String): Map<Int, String> = access.episodeIds(workId)

    @GetMapping("/works/{workId}/published-build-episodes")
    fun publishedBuildEpisodes(@PathVariable workId: String): List<PublishedBuildEpisode> =
        access.publishedBuildEpisodes(workId)

    @PostMapping("/works/{workId}/replacement-versions")
    fun replacementContentVersions(
        @PathVariable workId: String,
        @RequestBody selected: Map<Int, String>,
    ): Map<Int, String> = access.replacementContentVersions(workId, selected)

    @GetMapping("/works/with-cover")
    fun worksWithCover(@RequestParam ids: List<String>): Set<String> = access.worksWithCover(ids)

    @GetMapping("/works/{workId}/manuscript-build-sources")
    fun manuscriptBuildSources(
        @PathVariable workId: String,
        @RequestParam owner: String,
    ): List<PublishedBuildEpisode> = access.manuscriptBuildSources(workId, owner)

    @GetMapping("/works/{workId}/legacy-setting-revision")
    fun legacySettingRevision(
        @PathVariable workId: String,
        @RequestParam owner: String,
    ): LegacyRevisionResponse = LegacyRevisionResponse(access.legacySettingRevision(workId, owner))

    @PostMapping("/manuscript-build/continue-update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun continueManuscriptBuildUpdate(@RequestBody body: ManuscriptBuildFinished) {
        preprocessing.continueUpdate(body)
    }

    @PostMapping("/events")
    fun save(@RequestBody request: ContentEventRequest): ResponseEntity<ContentEventResponse> {
        val saved = events.save(request)
        return ResponseEntity.status(if (saved.created) HttpStatus.ACCEPTED else HttpStatus.OK).body(saved)
    }

    data class WorldLinkBody(val worldId: UUID?)
    data class WorldStudioIdResponse(val worldId: UUID?)
    data class ActiveGenreResponse(val active: Boolean)
    data class LegacyRevisionResponse(val revision: Int)
}
