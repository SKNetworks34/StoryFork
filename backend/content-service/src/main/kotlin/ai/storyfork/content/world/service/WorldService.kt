package ai.storyfork.content.world.service

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content._common.helper.contentKey
import ai.storyfork.content.episode.entity.EpisodeEntity
import ai.storyfork.content.episode.repository.EpisodeCurrentRepository
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.episode_version.repository.CheckpointSettingRepository
import ai.storyfork.content.episode_version.service.dto.RevertRequest
import ai.storyfork.content.fork.entity.ForkSourceSettingEntity
import ai.storyfork.content.fork.repository.ForkChangeDecisionRepository
import ai.storyfork.content.fork.repository.ForkRepository
import ai.storyfork.content.fork.repository.ForkSourceChangeRepository
import ai.storyfork.content.fork.repository.ForkSourceSettingRepository
import ai.storyfork.content.fork.repository.ForkWorldReferenceRepository
import ai.storyfork.content.fork.service.dto.ChangeRequest
import ai.storyfork.content.work.entity.WorkWorldHistoryEntity
import ai.storyfork.content.work.repository.WorkWorldHistoryRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.world.domain.Setting
import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.LegacyWorldContentEffects
import ai.storyfork.content.world.service.dto.LegacyWorldWriteResult
import ai.storyfork.content.world.service.dto.ReadingDocumentResponse
import ai.storyfork.content.world.service.dto.ReadingWorldResponse
import ai.storyfork.content.world.service.dto.SettingListResponse
import ai.storyfork.content.world.service.dto.SettingPayload
import ai.storyfork.content.world.service.dto.SettingRequest
import ai.storyfork.content.world.service.dto.SourceSnapshotsResult
import ai.storyfork.content.world.service.dto.WorldResponse
import ai.storyfork.content.world.service.dto.WorldSnapshotResult
import ai.storyfork.content.world.service.dto.toDomain
import ai.storyfork.content.worldclient.LegacyWorldClient
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * 옛 설정집 조율(Content). fork·회차·work_world_history는 여기서 읽고 쓰며,
 * 설정 표 쓰기는 World HTTP 한 번([LegacyWorldClient])에 맡긴다.
 * 순서는 [write]를 본다. Content TX·잠금 안에서 World HTTP를 부르지 않는다.
 */
@Service
class WorldService(
    private val access: WorkAccessService,
    private val legacy: LegacyWorldClient,
    private val workWorlds: WorkWorldHistoryRepository,
    private val currentEpisodes: EpisodeCurrentRepository,
    private val episodes: EpisodeRepository,
    private val forks: ForkRepository,
    private val references: ForkWorldReferenceRepository,
    private val sourceSettings: ForkSourceSettingRepository,
    private val checkpointSettings: CheckpointSettingRepository,
    private val changes: ForkSourceChangeRepository,
    private val decisions: ForkChangeDecisionRepository,
    @Qualifier("contentTransactions") private val contentTx: TransactionTemplate,
) {
    private val log = org.slf4j.LoggerFactory.getLogger(WorldService::class.java)

    fun read(id: String, owner: String): WorldResponse = legacy.read(context(access.own(id, owner)))

    fun publicRead(id: String, episode: Int): ReadingWorldResponse {
        val work = access.published(id)
        val ok = episode > 0 && currentEpisodes.findByWorkIdAndSequence(id, episode)?.readerVersionId != null
        return legacy.publicRead(context(work, readerEpisodeOk = ok), episode)
    }

    /** 따라가기 여부는 Content 정본(fork_world_reference)이라 World를 부르지 않는다. */
    fun isFollowingForContext(id: String): Boolean = references.findById(id).orElse(null)?.referenceStatus == "following"

    fun followingSettings(id: String, owner: String): List<Pair<Setting, ReadingDocumentResponse>> =
        legacy.followingSettings(context(access.own(id, owner))).map { it.first.toDomain() to it.second }

    fun historyForContext(id: String): SettingListResponse = legacy.history(context(access.get(id)))

    fun saveDraft(id: String, sid: String, owner: String, data: SettingRequest): WorldResponse =
        write(access.own(id, owner), episodeNumbers(data.setting)) { legacy.saveDraft(it, sid, data) }

    fun commit(id: String, sid: String, owner: String, expected: Int): WorldResponse =
        write(access.own(id, owner)) { legacy.commit(it, sid, expected) }

    fun revert(id: String, sid: String, owner: String, data: RevertRequest): WorldResponse =
        write(access.own(id, owner)) { legacy.revert(it, sid, data) }

    fun applySourceChange(id: String, owner: String, data: ChangeRequest) {
        write(access.own(id, owner)) { legacy.applySourceChange(it, data) }
    }

    /**
     * World 쓰기 한 번(TX·잠금 밖). 순서: 필요한 회차 행 확보(Content TX) → World 쓰기 → Content 효과(Content TX).
     * - Fork는 분리·원작 반영·복원이 원작 설정 범위를 이 작품으로 복사하므로, 그 범위 회차를 World 읽기로 미리 모아 확보한다(N2).
     * - World 쓰기가 실패하면 이번에 만든 회차만 지운다. World가 성공한 뒤 효과 단계가 실패하면 회차를 지우지 않는다
     *   (World 초안·버전이 그 회차를 가리킨다). 이때 Content가 옛 revision·following으로 남지만, World 쓰기는
     *   같은 문맥·revision이면 같은 id로 다시 쓰므로 재시도가 같은 상태로 수렴한다(N4).
     */
    private fun write(
        work: WorkAccessResult,
        numbers: List<Int> = emptyList(),
        call: (LegacyWorldContext) -> LegacyWorldWriteResult,
    ): WorldResponse {
        val needed = numbers + if (work.source == null) emptyList() else rangeEpisodes(legacy.read(context(work)))
        val reserved = contentTx.execute { ensureEpisodeRows(work.id, needed) }!!
        val result = try {
            call(context(work))
        } catch (error: RuntimeException) {
            release(work.id, reserved, error)
            throw error
        }
        applyEffects(work.id, result.effects)
        return result.response
    }

    private fun rangeEpisodes(world: WorldResponse): List<Int> =
        (world.history + world.drafts + world.changes.flatMap { listOfNotNull(it.before, it.after) })
            .flatMap { listOfNotNull(it.fromEpisode, it.toEpisode) }

    private fun release(workId: String, reserved: List<String>, error: RuntimeException) {
        if (reserved.isEmpty()) return
        try {
            contentTx.executeWithoutResult { reserved.forEach { episodes.deleteById(it) } }
        } catch (cleanup: RuntimeException) {
            error.addSuppressed(cleanup)
            log.warn("설정 저장 실패 뒤 미리 만든 회차 정리 실패 work={} episodes={}", workId, reserved, cleanup)
        }
    }

    fun snapshot(id: String, owner: String, number: Int): WorldSnapshotResult =
        legacy.snapshot(context(access.own(id, owner)), number).copy(workWorldHistoryId = historyId(id))

    /** 작품의 최신 작품-세계관 연결 이력 id(Content 정본). 회차 버전이 이 id를 기록한다. */
    fun historyId(id: String): String = workWorlds.findFirstByWorkIdOrderByRevisionNoDesc(id)?.id
        ?: throw ContentFailure(409, "작품의 세계관 연결이 없어요.")

    fun readCheckpoint(checkpoint: String, scopeWork: String): SettingListResponse {
        val versionIds = checkpointSettings.findAllByCheckpointId(checkpoint).map { it.settingVersionId }
        val eps = episodeBounds(scopeWork)
        return legacy.readVersions(versionIds, scopeWork, eps)
    }

    fun sourceSnapshots(id: String, owner: String): SourceSnapshotsResult =
        legacy.sourceSnapshots(context(access.own(id, owner)))

    /** 작품 생성: World 멱등 ensure 후 Content가 work_world_history를 쓴다(TX 밖에서 World 호출). */
    fun ensureForWork(id: String, owner: String, title: String) {
        legacy.ensure(id, owner, title.trim() + " 설정집")
    }

    fun deleteOrphanWorld(id: String) = legacy.deleteIfOrphan(id)


    fun hasDocument(worldId: String, logicalId: String): Boolean = legacy.hasDocument(worldId, logicalId)

    /** 체크포인트 등 Content 인가 뒤 World에 넘길 문맥. */
    fun contextFor(id: String, owner: String): LegacyWorldContext = context(access.own(id, owner))

    private fun context(
        work: WorkAccessResult,
        readerEpisodeOk: Boolean = true,
    ): LegacyWorldContext {
        val f = forks.findById(work.id).orElse(null)
        val reference = f?.let { references.findById(work.id).orElseThrow() }
        val mode = reference?.referenceStatus ?: "own"
        val source = work.source?.let { access.get(it.workId) }
        val workEpisodes = episodes.findAllByWorkIdOrderBySequence(work.id)
        val sourceEpisodes = source?.let { episodes.findAllByWorkIdOrderBySequence(it.id) }.orEmpty()
        val episodeIds = workEpisodes.associate { it.sequence to it.id }.toMutableMap()
        val episodeBounds = LinkedHashMap<String, LegacyWorldContext.EpisodeBound>()
        (workEpisodes + sourceEpisodes).forEach {
            episodeBounds[it.id] = LegacyWorldContext.EpisodeBound(it.workId, it.sequence)
        }
        val basisSettings = f?.let {
            readCheckpoint(it.sourceCheckpointId, it.sourceWorkId).items
        }.orEmpty()
        val snapshotIds = if (f != null) sourceSettings.findAllByForkWorkId(work.id).map { it.settingVersionId } else emptyList()
        val decisionMap = if (f != null) {
            val byId = changes.findAllByForkWorkId(work.id).associateBy { it.id }
            decisions.findAllBySourceChangeIdInOrderByDecidedAtAscIdAsc(byId.keys)
                .associate { byId.getValue(it.sourceChangeId).sourceChangeRef to it.decision }
        } else emptyMap()
        return LegacyWorldContext(
            workId = work.id,
            ownerId = work.ownerId,
            title = work.title,
            worldId = work.worldId,
            mode = mode,
            forkRevision = f?.worldRevision,
            sourceWorldId = source?.worldId,
            sourceWorkId = source?.id,
            sourceEpisode = work.source?.episode,
            sourceVersion = work.source?.version,
            basisSettings = basisSettings,
            sourceSnapshotVersionIds = snapshotIds,
            decisions = decisionMap,
            episodes = episodeBounds,
            episodeIds = episodeIds,
            readerEpisodeOk = readerEpisodeOk,
            sourceDeleted = source?.deleted == true || work.source?.deleted == true,
        )
    }

    private fun episodeNumbers(setting: SettingPayload): List<Int> =
        listOfNotNull(setting.fromEpisode, setting.toEpisode)

    /** 새로 만든 회차 id 목록을 돌려준다(실패 시 보상 삭제용). */
    private fun ensureEpisodeRows(workId: String, numbers: Collection<Int>): List<String> {
        val created = mutableListOf<String>()
        numbers.filter { it > 0 }.distinct().forEach { number ->
            if (episodes.findByWorkIdAndSequence(workId, number) == null) {
                // 결정적 id: World 버전이 가리키는 회차가 보상 삭제·재시도 뒤에도 같은 id로 다시 생긴다.
                val id = ai.storyfork.content._common.helper.episodeId(workId, number)
                episodes.saveAndFlush(EpisodeEntity(id = id, workId = workId, sequence = number))
                created += id
            }
        }
        return created
    }

    private fun episodeBounds(scopeWork: String): Map<String, LegacyWorldContext.EpisodeBound> =
        episodes.findAllByWorkIdOrderBySequence(scopeWork)
            .associate { it.id to LegacyWorldContext.EpisodeBound(it.workId, it.sequence) }

    private fun applyEffects(workId: String, effects: LegacyWorldContentEffects) {
        if (effects.workWorldId == null && effects.forkRevision == null && effects.forkMode == null &&
            !effects.detached && effects.sourceSettings.isEmpty()
        ) return
        contentTx.executeWithoutResult {
            val worldId = effects.workWorldId
            if (worldId != null) {
                val current = workWorlds.findFirstByWorkIdOrderByRevisionNoDesc(workId)
                if (current?.worldId != worldId) {
                    val revision = (current?.revisionNo ?: -1) + 1
                    workWorlds.saveAndFlush(
                        WorkWorldHistoryEntity(
                            id = contentKey("work-world", workId, revision.toString()),
                            workId = workId, worldId = worldId, revisionNo = revision,
                        ),
                    )
                }
            }
            val f = forks.findById(workId).orElse(null) ?: return@executeWithoutResult
            effects.forkRevision?.let { f.worldRevision = it }
            val ref = references.findById(workId).orElse(null) ?: return@executeWithoutResult
            effects.forkMode?.let { ref.referenceStatus = it }
            if (effects.detached && ref.detachedAt == null) {
                ref.detachedAt = Instant.now().truncatedTo(ChronoUnit.MICROS)
            }
            effects.sourceSettings.forEach { s ->
                val key = ForkSourceSettingEntity.Key(workId, s.settingDocumentId)
                if (!sourceSettings.existsById(key)) {
                    sourceSettings.save(
                        ForkSourceSettingEntity(
                            forkWorkId = workId,
                            settingDocumentId = s.settingDocumentId,
                            settingVersionId = s.settingVersionId,
                        ),
                    )
                }
            }
        }
    }
}
