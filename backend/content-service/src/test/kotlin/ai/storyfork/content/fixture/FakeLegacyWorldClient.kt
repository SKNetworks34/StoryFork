package ai.storyfork.content.fixture

import ai.storyfork.content.episode_version.service.dto.RevertRequest
import ai.storyfork.content.fork.service.dto.ChangeRequest
import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.LegacyWorldContentEffects
import ai.storyfork.content.world.service.dto.LegacyWorldWriteResult
import ai.storyfork.content.world.domain.selectSettings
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
import ai.storyfork.content.world.service.dto.toDomain
import ai.storyfork.content.worldclient.LegacyWorldClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Content 통합 테스트용 옛 설정집 대역. CI에 World 프로세스를 띄우지 않는다(운영 코드 fallback 없음).
 */
class FakeLegacyWorldClient : LegacyWorldClient {
    private val worlds = ConcurrentHashMap<String, Pair<String, String>>() // id -> owner, name
    private val settings = ConcurrentHashMap<String, MutableList<SettingPayload>>() // workId -> settings
    private val episodeRefs = ConcurrentHashMap.newKeySet<String>()

    override fun ensure(id: String, ownerId: String, name: String) {
        worlds.putIfAbsent(id, ownerId to name)
    }

    override fun deleteIfOrphan(id: String) {
        if (settings[id].isNullOrEmpty()) worlds.remove(id)
    }

    override fun read(ctx: LegacyWorldContext): WorldResponse = emptyWorld(ctx)

    override fun publicRead(ctx: LegacyWorldContext, episode: Int): ReadingWorldResponse {
        if (episode <= 0 || !ctx.readerEpisodeOk) {
            throw ai.storyfork.content._common.exception.ContentFailure(404, "공개된 회차를 찾을 수 없어요.")
        }
        val docs = selectSettings(settings[ctx.workId].orEmpty().map { it.toDomain() }, episode, public = true).map { s ->
            ReadingDocumentResponse(
                s.id, s.versionId, s.category, s.name, s.content,
                emptyList(), s.tags, emptyList(), "#7C8A9E", null, episode, null,
                emptyList(), emptyList(), emptyList(),
            )
        }
        return ReadingWorldResponse(ctx.workId, episode, docs)
    }

    override fun history(ctx: LegacyWorldContext): SettingListResponse =
        if (ctx.mode == "following" && ctx.sourceDeleted) SettingListResponse(emptyList())
        else SettingListResponse(settings[ctx.workId].orEmpty())

    override fun followingSettings(ctx: LegacyWorldContext): List<Pair<SettingPayload, ReadingDocumentResponse>> {
        if (ctx.sourceDeleted || ctx.mode != "following") return emptyList()
        return settings[ctx.workId].orEmpty().filter { it.visibility == "public" }.map { setting ->
            setting to ReadingDocumentResponse(
                setting.id, setting.versionId, setting.category, setting.name, setting.content,
                emptyList(), setting.tags, emptyList(), "#7C8A9E", null, ctx.sourceEpisode, null,
                emptyList(), emptyList(), emptyList(),
            )
        }
    }

    override fun isFollowing(ctx: LegacyWorldContext): Boolean = ctx.mode == "following"

    override fun saveDraft(ctx: LegacyWorldContext, sid: String, data: SettingRequest): LegacyWorldWriteResult {
        val list = settings.getOrPut(ctx.workId) { mutableListOf() }
        val setting = data.setting.copy(id = if (sid == "new") java.util.UUID.randomUUID().toString() else sid)
        list.removeAll { it.id == setting.id }
        list.add(setting)
        ctx.episodeIds[data.setting.fromEpisode]?.let { episodeRefs.add(it) }
        data.setting.toEpisode?.let { n -> ctx.episodeIds[n]?.let { episodeRefs.add(it) } }
        return LegacyWorldWriteResult(
            emptyWorld(ctx, list).copy(draft = setting, drafts = listOf(setting)),
            LegacyWorldContentEffects(workWorldId = ctx.worldId, forkRevision = (ctx.forkRevision ?: 0) + 1),
        )
    }

    override fun commit(ctx: LegacyWorldContext, sid: String, revision: Int): LegacyWorldWriteResult =
        LegacyWorldWriteResult(emptyWorld(ctx), LegacyWorldContentEffects(forkRevision = revision + 1))

    override fun revert(ctx: LegacyWorldContext, sid: String, data: RevertRequest): LegacyWorldWriteResult =
        LegacyWorldWriteResult(emptyWorld(ctx), LegacyWorldContentEffects(forkRevision = data.revision + 1))

    override fun applySourceChange(ctx: LegacyWorldContext, data: ChangeRequest): LegacyWorldWriteResult =
        LegacyWorldWriteResult(emptyWorld(ctx), LegacyWorldContentEffects(forkRevision = data.revision + 1))

    override fun snapshot(ctx: LegacyWorldContext, number: Int): WorldSnapshotResult =
        WorldSnapshotResult(ctx.worldId, "", settings[ctx.workId].orEmpty())

    override fun sourceSnapshots(ctx: LegacyWorldContext): SourceSnapshotsResult =
        SourceSnapshotsResult(ctx.sourceWorldId ?: ctx.worldId, emptyList(), emptyList())

    override fun readVersions(
        versionIds: List<String>,
        scopeWork: String,
        episodes: Map<String, LegacyWorldContext.EpisodeBound>,
    ): SettingListResponse = SettingListResponse(emptyList())

    override fun createCheckpoint(ctx: LegacyWorldContext): WorldCheckpointResponse =
        WorldCheckpointResponse(java.util.UUID.randomUUID().toString(), java.time.Instant.EPOCH.toString(), emptyList())

    override fun listCheckpoints(workId: String): List<WorldCheckpointSummary> = emptyList()

    override fun readCheckpoint(workId: String, id: String): WorldCheckpointResponse =
        WorldCheckpointResponse(id, java.time.Instant.EPOCH.toString(), emptyList())

    override fun hasDocument(worldId: String, logicalId: String): Boolean =
        settings[worldId].orEmpty().any { it.id == logicalId }


    override fun referencesEpisode(episodeId: String): Boolean = episodeId in episodeRefs

    /** World 쿼리처럼 소유자의, Content가 넘긴 세계관만 센다(삭제한 작품의 세계관은 Content가 넘기지 않는다). */
    override fun storageItems(owner: String, worldIds: Collection<String>): List<StorageItem> =
        worldIds.flatMap { id ->
            val world = worlds[id]?.takeIf { it.first == owner } ?: return@flatMap emptyList()
            settings[id].orEmpty().map { StorageItem("document:${it.id}", "setting", it.name, world.second, it.content.toByteArray().size.toLong()) }
        }

    private fun emptyWorld(ctx: LegacyWorldContext, list: List<SettingPayload> = settings[ctx.workId].orEmpty()) =
        WorldResponse(
            id = ctx.workId,
            name = ctx.title + " 설정집",
            revision = ctx.forkRevision ?: 0,
            mode = ctx.mode,
            basis = null,
            draft = null,
            drafts = emptyList(),
            settings = list,
            history = list,
            sourceToken = "fake",
            changes = emptyList(),
        )
}
