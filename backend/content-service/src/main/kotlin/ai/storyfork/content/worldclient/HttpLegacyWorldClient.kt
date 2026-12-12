package ai.storyfork.content.worldclient

import ai.storyfork.content.episode_version.service.dto.RevertRequest
import ai.storyfork.content.fork.service.dto.ChangeRequest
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
import org.springframework.core.ParameterizedTypeReference
import org.springframework.web.client.RestClient

class HttpLegacyWorldClient(private val client: RestClient) : LegacyWorldClient {
    override fun ensure(id: String, ownerId: String, name: String) {
        callWorld {
            client.put().uri("/internal/v1/content-port/works/{id}/world/ensure", id)
                .body(mapOf("ownerId" to ownerId, "name" to name))
                .retrieve().toBodilessEntity()
        }
    }

    override fun read(ctx: LegacyWorldContext): WorldResponse =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/read", ctx.workId)
                .body(ctx).retrieve().body(WorldResponse::class.java)!!
        }

    override fun publicRead(ctx: LegacyWorldContext, episode: Int): ReadingWorldResponse =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/public-read?episode={episode}", ctx.workId, episode)
                .body(ctx).retrieve().body(ReadingWorldResponse::class.java)!!
        }

    override fun history(ctx: LegacyWorldContext): SettingListResponse =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/history", ctx.workId)
                .body(ctx).retrieve().body(SettingListResponse::class.java)!!
        }

    override fun followingSettings(ctx: LegacyWorldContext): List<Pair<SettingPayload, ReadingDocumentResponse>> =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/following-settings", ctx.workId)
                .body(ctx).retrieve().body(FollowingSettingsResponse::class.java)!!
                .items.map { it.setting to it.reading }
        }

    override fun isFollowing(ctx: LegacyWorldContext): Boolean =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/is-following", ctx.workId)
                .body(ctx).retrieve().body(FollowingFlag::class.java)!!.following
        }

    override fun saveDraft(ctx: LegacyWorldContext, sid: String, data: SettingRequest): LegacyWorldWriteResult =
        write(ctx, "/internal/v1/content-port/works/{id}/settings/{sid}/draft", sid, data)

    override fun commit(ctx: LegacyWorldContext, sid: String, revision: Int): LegacyWorldWriteResult =
        write(ctx, "/internal/v1/content-port/works/{id}/settings/{sid}/commit", sid, mapOf("revision" to revision))

    override fun revert(ctx: LegacyWorldContext, sid: String, data: RevertRequest): LegacyWorldWriteResult =
        write(ctx, "/internal/v1/content-port/works/{id}/settings/{sid}/revert", sid, data)

    override fun applySourceChange(ctx: LegacyWorldContext, data: ChangeRequest): LegacyWorldWriteResult =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/apply-source-change", ctx.workId)
                .body(mapOf("ctx" to ctx, "data" to data)).retrieve().body(LegacyWorldWriteResult::class.java)!!
        }

    override fun snapshot(ctx: LegacyWorldContext, number: Int): WorldSnapshotResult =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/snapshot?number={number}", ctx.workId, number)
                .body(ctx).retrieve().body(WorldSnapshotResult::class.java)!!
        }

    override fun sourceSnapshots(ctx: LegacyWorldContext): SourceSnapshotsResult =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/source-snapshots", ctx.workId)
                .body(ctx).retrieve().body(SourceSnapshotsResult::class.java)!!
        }

    override fun readVersions(
        versionIds: List<String>,
        scopeWork: String,
        episodes: Map<String, LegacyWorldContext.EpisodeBound>,
    ): SettingListResponse =
        callWorld {
            client.post().uri("/internal/v1/content-port/setting-versions/read")
                .body(mapOf("versionIds" to versionIds, "scopeWork" to scopeWork, "episodes" to episodes))
                .retrieve().body(SettingListResponse::class.java)!!
        }

    override fun createCheckpoint(ctx: LegacyWorldContext): WorldCheckpointResponse =
        callWorld {
            client.post().uri("/internal/v1/content-port/works/{id}/world/checkpoints", ctx.workId)
                .body(ctx).retrieve().body(WorldCheckpointResponse::class.java)!!
        }

    override fun listCheckpoints(workId: String): List<WorldCheckpointSummary> =
        callWorld {
            client.get().uri("/internal/v1/content-port/works/{id}/world/checkpoints", workId)
                .retrieve().body(object : ParameterizedTypeReference<List<WorldCheckpointSummary>>() {})!!
        }

    override fun readCheckpoint(workId: String, id: String): WorldCheckpointResponse =
        callWorld {
            client.get().uri("/internal/v1/content-port/works/{id}/world/checkpoints/{checkpointId}", workId, id)
                .retrieve().body(WorldCheckpointResponse::class.java)!!
        }

    override fun hasDocument(worldId: String, logicalId: String): Boolean =
        callWorld {
            client.get().uri("/internal/v1/content-port/worlds/{worldId}/settings/{logicalId}/exists", worldId, logicalId)
                .retrieve().body(ExistsBody::class.java)!!.exists
        }

    override fun hasSettings(worldId: String): Boolean =
        callWorld {
            client.get().uri("/internal/v1/content-port/worlds/{worldId}/has-settings", worldId)
                .retrieve().body(ExistsBody::class.java)!!.exists
        }

    override fun referencesEpisode(episodeId: String): Boolean =
        callWorld {
            client.get().uri("/internal/v1/content-port/episodes/{episodeId}/visibility-references", episodeId)
                .retrieve().body(ExistsBody::class.java)!!.exists
        }

    override fun storageItems(owner: String, worldIds: Collection<String>): List<StorageItem> =
        callWorld {
            if (worldIds.isEmpty()) emptyList()
            else client.get()
                .uri("/internal/v1/content-port/legacy-storage-items?owner={owner}&worldIds={worldIds}", owner, worldIds.joinToString(","))
                .retrieve().body(object : ParameterizedTypeReference<List<StorageItem>>() {})!!
        }

    override fun deleteIfOrphan(id: String) {
        callWorld {
            client.delete().uri("/internal/v1/content-port/works/{id}/world", id)
                .retrieve().toBodilessEntity()
        }
    }

    private fun write(ctx: LegacyWorldContext, path: String, sid: String, data: Any): LegacyWorldWriteResult =
        callWorld {
            client.method(if (path.endsWith("/draft")) org.springframework.http.HttpMethod.PUT else org.springframework.http.HttpMethod.POST)
                .uri(path, ctx.workId, sid)
                .body(mapOf("ctx" to ctx, "data" to data))
                .retrieve().body(LegacyWorldWriteResult::class.java)!!
        }

    private data class ExistsBody(val exists: Boolean = false)
    private data class FollowingFlag(val following: Boolean = false)
    private data class FollowingSettingItem(val setting: SettingPayload, val reading: ReadingDocumentResponse)
    private data class FollowingSettingsResponse(val items: List<FollowingSettingItem> = emptyList())
}
