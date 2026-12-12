package ai.storyfork.world.legacy.controller

import ai.storyfork.world.legacy.service.WorldCheckpointService
import ai.storyfork.world.legacy.service.WorldService
import ai.storyfork.world.legacy.service.dto.ChangeRequest
import ai.storyfork.world.legacy.service.dto.EnsureLegacyWorldRequest
import ai.storyfork.world.legacy.service.dto.LegacyWorldContext
import ai.storyfork.world.legacy.service.dto.LegacyWorldWriteResult
import ai.storyfork.world.legacy.service.dto.ReadingWorldResponse
import ai.storyfork.world.legacy.service.dto.RevertRequest
import ai.storyfork.world.legacy.service.dto.RevisionRequest
import ai.storyfork.world.legacy.service.dto.SettingListResponse
import ai.storyfork.world.legacy.service.dto.SettingPayload
import ai.storyfork.world.legacy.service.dto.SettingRequest
import ai.storyfork.world.legacy.service.dto.SourceSnapshotsResult
import ai.storyfork.world.legacy.service.dto.WorldCheckpointResponse
import ai.storyfork.world.legacy.service.dto.WorldCheckpointSummary
import ai.storyfork.world.legacy.service.dto.WorldResponse
import ai.storyfork.world.legacy.service.dto.WorldSnapshotResult
import ai.storyfork.world.storage.dto.StorageItem
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Content → World 옛 설정집 포트(계약 §9.1). */
@RestController
@RequestMapping("/internal/v1/content-port")
class InternalLegacyWorldPortController(
    private val worlds: WorldService,
    private val checkpoints: WorldCheckpointService,
) {
    @PutMapping("/works/{id}/world/ensure")
    fun ensure(@PathVariable id: String, @RequestBody body: EnsureLegacyWorldRequest) =
        worlds.ensure(id, body).let { EnsureResponse(it.id, it.revision) }

    @PostMapping("/works/{id}/world/read")
    fun read(@PathVariable id: String, @RequestBody ctx: LegacyWorldContext): WorldResponse = worlds.read(ctx.copy(workId = id))

    @PostMapping("/works/{id}/world/public-read")
    fun publicRead(
        @PathVariable id: String,
        @RequestParam episode: Int,
        @RequestBody ctx: LegacyWorldContext,
    ): ReadingWorldResponse = worlds.publicRead(ctx.copy(workId = id), episode)

    @PostMapping("/works/{id}/world/history")
    fun history(@PathVariable id: String, @RequestBody ctx: LegacyWorldContext): SettingListResponse =
        worlds.history(ctx.copy(workId = id))

    @PostMapping("/works/{id}/world/following-settings")
    fun followingSettings(@PathVariable id: String, @RequestBody ctx: LegacyWorldContext): FollowingSettingsResponse {
        val pairs = worlds.followingSettings(ctx.copy(workId = id))
        return FollowingSettingsResponse(pairs.map { FollowingSettingItem(it.first, it.second) })
    }

    @PostMapping("/works/{id}/world/is-following")
    fun isFollowing(@PathVariable id: String, @RequestBody ctx: LegacyWorldContext): FollowingFlag =
        FollowingFlag(worlds.isFollowing(ctx.copy(workId = id)))

    @PutMapping("/works/{id}/settings/{sid}/draft")
    fun draft(
        @PathVariable id: String,
        @PathVariable sid: String,
        @RequestBody body: LegacyWriteBody<SettingRequest>,
    ): LegacyWorldWriteResult = worlds.saveDraft(body.ctx.copy(workId = id), sid, body.data)

    @PostMapping("/works/{id}/settings/{sid}/commit")
    fun commit(
        @PathVariable id: String,
        @PathVariable sid: String,
        @RequestBody body: LegacyWriteBody<RevisionRequest>,
    ): LegacyWorldWriteResult = worlds.commit(body.ctx.copy(workId = id), sid, body.data.revision)

    @PostMapping("/works/{id}/settings/{sid}/revert")
    fun revert(
        @PathVariable id: String,
        @PathVariable sid: String,
        @RequestBody body: LegacyWriteBody<RevertRequest>,
    ): LegacyWorldWriteResult = worlds.revert(body.ctx.copy(workId = id), sid, body.data)

    @PostMapping("/works/{id}/world/apply-source-change")
    fun applySourceChange(
        @PathVariable id: String,
        @RequestBody body: LegacyWriteBody<ChangeRequest>,
    ): LegacyWorldWriteResult = worlds.applySourceChange(body.ctx.copy(workId = id), body.data)

    @PostMapping("/works/{id}/world/snapshot")
    fun snapshot(
        @PathVariable id: String,
        @RequestParam number: Int,
        @RequestBody ctx: LegacyWorldContext,
    ): WorldSnapshotResult = worlds.snapshot(ctx.copy(workId = id), number)

    @PostMapping("/works/{id}/world/source-snapshots")
    fun sourceSnapshots(@PathVariable id: String, @RequestBody ctx: LegacyWorldContext): SourceSnapshotsResult =
        worlds.sourceSnapshots(ctx.copy(workId = id))

    @PostMapping("/setting-versions/read")
    fun readVersions(@RequestBody body: VersionReadBody): SettingListResponse =
        worlds.readVersions(body.versionIds, body.scopeWork, body.episodes)

    @PostMapping("/works/{id}/world/checkpoints")
    @ResponseStatus(HttpStatus.CREATED)
    fun createCheckpoint(@PathVariable id: String, @RequestBody ctx: LegacyWorldContext): WorldCheckpointResponse =
        checkpoints.create(ctx.copy(workId = id))

    @GetMapping("/works/{id}/world/checkpoints")
    fun listCheckpoints(@PathVariable id: String): List<WorldCheckpointSummary> = checkpoints.list(id)

    @GetMapping("/works/{id}/world/checkpoints/{checkpointId}")
    fun readCheckpoint(
        @PathVariable id: String,
        @PathVariable checkpointId: String,
    ): WorldCheckpointResponse = checkpoints.read(id, checkpointId)

    @GetMapping("/worlds/{worldId}/settings/{logicalId}/exists")
    fun hasDocument(@PathVariable worldId: String, @PathVariable logicalId: String): ExistsBody =
        ExistsBody(worlds.hasDocument(worldId, logicalId))

    @GetMapping("/worlds/{worldId}/has-settings")
    fun hasSettings(@PathVariable worldId: String): ExistsBody = ExistsBody(worlds.hasSettings(worldId))

    @GetMapping("/episodes/{episodeId}/visibility-references")
    fun referencesEpisode(@PathVariable episodeId: String): ExistsBody =
        ExistsBody(worlds.referencesEpisode(episodeId))

    @GetMapping("/legacy-storage-items")
    fun storageItems(
        @RequestParam owner: String,
        @RequestParam(required = false, defaultValue = "") worldIds: String,
    ): List<StorageItem> =
        worlds.storageItems(owner, worldIds.split(',').map { it.trim() }.filter { it.isNotEmpty() })

    @DeleteMapping("/works/{id}/world")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteIfOrphan(@PathVariable id: String) = worlds.deleteIfOrphan(id)

    data class EnsureResponse(val id: String, val revision: Int)
    data class ExistsBody(val exists: Boolean)
    data class FollowingFlag(val following: Boolean)
    data class FollowingSettingItem(val setting: SettingPayload, val reading: ai.storyfork.world.legacy.service.dto.ReadingDocumentResponse)
    data class FollowingSettingsResponse(val items: List<FollowingSettingItem>)
    data class LegacyWriteBody<T>(val ctx: LegacyWorldContext, val data: T)
    data class VersionReadBody(
        val versionIds: List<String>,
        val scopeWork: String,
        val episodes: Map<String, ai.storyfork.world.legacy.service.dto.EpisodeBound> = emptyMap(),
    )
}
