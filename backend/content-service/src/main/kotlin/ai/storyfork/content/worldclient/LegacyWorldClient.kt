package ai.storyfork.content.worldclient

import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.LegacyWorldWriteResult
import ai.storyfork.content.world.service.dto.ReadingDocumentResponse
import ai.storyfork.content.world.service.dto.ReadingWorldResponse
import ai.storyfork.content.world.service.dto.SettingListResponse
import ai.storyfork.content.world.service.dto.SettingPayload
import ai.storyfork.content.world.service.dto.SettingRequest
import ai.storyfork.content.world.service.dto.SourceSnapshotsResult
import ai.storyfork.content.world.service.dto.WorldCheckpointResponse
import ai.storyfork.content.world.service.dto.WorldCheckpointSummary
import ai.storyfork.content.world.service.dto.WorldResponse
import ai.storyfork.content.world.service.dto.WorldSnapshotResult
import ai.storyfork.content.episode_version.service.dto.RevertRequest
import ai.storyfork.content.fork.service.dto.ChangeRequest

/** Content → World 옛 설정집 포트. */
interface LegacyWorldClient {
    fun ensure(id: String, ownerId: String, name: String)
    fun read(ctx: LegacyWorldContext): WorldResponse
    fun publicRead(ctx: LegacyWorldContext, episode: Int): ReadingWorldResponse
    fun history(ctx: LegacyWorldContext): SettingListResponse
    fun followingSettings(ctx: LegacyWorldContext): List<Pair<SettingPayload, ReadingDocumentResponse>>
    fun isFollowing(ctx: LegacyWorldContext): Boolean
    fun saveDraft(ctx: LegacyWorldContext, sid: String, data: SettingRequest): LegacyWorldWriteResult
    fun commit(ctx: LegacyWorldContext, sid: String, revision: Int): LegacyWorldWriteResult
    fun revert(ctx: LegacyWorldContext, sid: String, data: RevertRequest): LegacyWorldWriteResult
    fun applySourceChange(ctx: LegacyWorldContext, data: ChangeRequest): LegacyWorldWriteResult
    fun snapshot(ctx: LegacyWorldContext, number: Int): WorldSnapshotResult
    fun sourceSnapshots(ctx: LegacyWorldContext): SourceSnapshotsResult
    fun readVersions(versionIds: List<String>, scopeWork: String, episodes: Map<String, LegacyWorldContext.EpisodeBound>): SettingListResponse
    fun createCheckpoint(ctx: LegacyWorldContext): WorldCheckpointResponse
    fun listCheckpoints(workId: String): List<WorldCheckpointSummary>
    fun readCheckpoint(workId: String, id: String): WorldCheckpointResponse
    fun hasDocument(worldId: String, logicalId: String): Boolean
    fun hasSettings(worldId: String): Boolean
    /** 설정 공개 범위가 이 회차 id를 시작·끝으로 쓰는지. */
    fun referencesEpisode(episodeId: String): Boolean
    fun storageItems(owner: String, worldIds: Collection<String> = emptyList()): List<StorageItem>
    /** Content 작품 생성 실패 보상. 없으면 무시. */
    fun deleteIfOrphan(id: String)
}
