package ai.storyfork.world.legacy.service.dto

/** Content가 계산해 World 한 호출에 실어 보내는 옛 설정집 문맥(포크·회차는 Content 소유). */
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
    /** episode id → (workId, sequence). Visibility range soft 참조 해석용. */
    val episodes: Map<String, EpisodeBound> = emptyMap(),
    /** 이 작품 회차 번호 → episode id. 설정 저장 때 range에 쓴다. */
    val episodeIds: Map<Int, String> = emptyMap(),
    val readerEpisodeOk: Boolean = true,
    /** 따라가는 Fork의 원작이 소프트 삭제됐으면 true. Content가 채운다. */
    val sourceDeleted: Boolean = false,
)

data class EpisodeBound(val workId: String, val sequence: Int)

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

data class EnsureLegacyWorldRequest(val ownerId: String, val name: String)

data class RevertRequest(val revision: Int, val versionId: String)
data class ChangeRequest(val revision: Int, val changeId: String, val decision: String)
data class RevisionRequest(val revision: Int)
