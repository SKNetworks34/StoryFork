package ai.storyfork.content.world.service.dto

/** Content → World 옛 설정집 호출 문맥. Content가 fork·회차를 읽어 채운다. */
data class LegacyWorldContext(
    val workId: String,
    val ownerId: String,
    val title: String,
    val worldId: String,
    val mode: String = "own",
    val forkRevision: Int? = null,
    val sourceWorldId: String? = null,
    val sourceWorkId: String? = null,
    val sourceEpisode: Int? = null,
    val sourceVersion: Int? = null,
    val basisSettings: List<SettingPayload> = emptyList(),
    val sourceSnapshotVersionIds: List<String> = emptyList(),
    val decisions: Map<String, String> = emptyMap(),
    val episodes: Map<String, EpisodeBound> = emptyMap(),
    val episodeIds: Map<Int, String> = emptyMap(),
    val readerEpisodeOk: Boolean = true,
    /** 따라가는 Fork의 원작이 소프트 삭제됐으면 true. */
    val sourceDeleted: Boolean = false,
) {
    data class EpisodeBound(val workId: String, val sequence: Int)
}

data class LegacyWorldWriteResult(
    val response: WorldResponse,
    val effects: LegacyWorldContentEffects = LegacyWorldContentEffects(),
)

data class LegacyWorldContentEffects(
    val workWorldId: String? = null,
    val forkRevision: Int? = null,
    val forkMode: String? = null,
    val detached: Boolean = false,
    val sourceSettings: List<LegacySourceSettingRef> = emptyList(),
)

data class LegacySourceSettingRef(
    val settingDocumentId: String,
    val settingVersionId: String,
)
