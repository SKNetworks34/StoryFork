package ai.storyfork.world.legacy.service

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world._common.exception.checkContent
import ai.storyfork.world._common.helper.contentKey
import ai.storyfork.world._common.helper.settingDocumentId
import ai.storyfork.world._common.helper.settingVersionId
import ai.storyfork.world.legacy.domain.Setting
import ai.storyfork.world.legacy.domain.WorldState
import ai.storyfork.world.legacy.domain.followingHistory
import ai.storyfork.world.legacy.domain.selectSettings
import ai.storyfork.world.legacy.domain.settingsToken
import ai.storyfork.world.legacy.domain.validateSetting
import ai.storyfork.world.legacy.entity.SettingDocumentEntity
import ai.storyfork.world.legacy.entity.SettingDocumentTagEntity
import ai.storyfork.world.legacy.entity.SettingDraftEntity
import ai.storyfork.world.legacy.entity.SettingKnowledgeScopeEntity
import ai.storyfork.world.legacy.entity.SettingOriginEntity
import ai.storyfork.world.legacy.entity.SettingTagEntity
import ai.storyfork.world.legacy.entity.SettingVersionEntity
import ai.storyfork.world.legacy.entity.SettingVersionTagEntity
import ai.storyfork.world.legacy.entity.SettingVisibilityHistoryEntity
import ai.storyfork.world.legacy.entity.SettingVisibilityRangeEntity
import ai.storyfork.world.legacy.entity.WorldEntity
import ai.storyfork.world.legacy.repository.SettingDocumentRepository
import ai.storyfork.world.legacy.repository.SettingDocumentTagRepository
import ai.storyfork.world.legacy.repository.SettingDraftRepository
import ai.storyfork.world.legacy.repository.SettingKnowledgeScopeRepository
import ai.storyfork.world.legacy.repository.SettingOriginRepository
import ai.storyfork.world.legacy.repository.SettingReadingDetailRepository
import ai.storyfork.world.legacy.repository.SettingTagRepository
import ai.storyfork.world.legacy.repository.SettingVersionRepository
import ai.storyfork.world.legacy.repository.SettingVersionTagRepository
import ai.storyfork.world.legacy.repository.SettingVisibilityHistoryRepository
import ai.storyfork.world.legacy.repository.SettingVisibilityRangeRepository
import ai.storyfork.world.legacy.repository.WorldRepository
import ai.storyfork.world.legacy.service.dto.BasisResponse
import ai.storyfork.world.legacy.service.dto.ChangeRequest
import ai.storyfork.world.legacy.service.dto.EnsureLegacyWorldRequest
import ai.storyfork.world.legacy.service.dto.LegacySourceSettingRef
import ai.storyfork.world.legacy.service.dto.LegacyWorldContentEffects
import ai.storyfork.world.legacy.service.dto.LegacyWorldContext
import ai.storyfork.world.legacy.service.dto.LegacyWorldWriteResult
import ai.storyfork.world.legacy.service.dto.ReadingWorldResponse
import ai.storyfork.world.legacy.service.dto.RevertRequest
import ai.storyfork.world.legacy.service.dto.SettingListResponse
import ai.storyfork.world.legacy.service.dto.SettingPayload
import ai.storyfork.world.legacy.service.dto.SettingRequest
import ai.storyfork.world.legacy.service.dto.SourceSnapshotsResult
import ai.storyfork.world.legacy.service.dto.WorldChangeResponse
import ai.storyfork.world.legacy.service.dto.WorldResponse
import ai.storyfork.world.legacy.service.dto.WorldSnapshotResult
import ai.storyfork.world.legacy.service.dto.toDomain
import ai.storyfork.world.legacy.service.dto.toPayload
import ai.storyfork.world.storage.dto.StorageItem
import jakarta.persistence.EntityManager
import java.time.Instant
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 옛 설정집 정본. Content 표는 읽지 않으며 [LegacyWorldContext]로만 받는다.
 */
@Service
@Transactional(transactionManager = "legacyWorldTransactionManager")
class WorldService(
    private val worlds: WorldRepository,
    private val documents: SettingDocumentRepository,
    private val versions: SettingVersionRepository,
    private val readingDetails: SettingReadingDetailRepository,
    private val drafts: SettingDraftRepository,
    private val visibility: SettingVisibilityHistoryRepository,
    private val ranges: SettingVisibilityRangeRepository,
    private val tags: SettingTagRepository,
    private val versionTags: SettingVersionTagRepository,
    private val documentTags: SettingDocumentTagRepository,
    private val knowledge: SettingKnowledgeScopeRepository,
    private val origins: SettingOriginRepository,
    @Qualifier("legacyWorldEntityManager") private val em: EntityManager,
) {
    private data class Loaded(
        val ctx: LegacyWorldContext,
        val state: WorldState,
        val basis: BasisResponse?,
        val sourceHistory: List<Setting>,
    )

    fun ensure(id: String, request: EnsureLegacyWorldRequest): WorldEntity {
        val existing = worlds.findById(id).orElse(null)
        if (existing != null) return existing
        return worlds.saveAndFlush(WorldEntity(id = id, ownerId = request.ownerId, name = request.name))
    }

    fun hasDocument(worldId: String, logicalId: String): Boolean =
        documents.existsById(settingDocumentId(worldId, logicalId))

    fun referencedEpisodes(episodeIds: Collection<String>): Set<String> =
        if (episodeIds.isEmpty()) emptySet() else (ranges.startsIn(episodeIds) + ranges.endsIn(episodeIds)).toSet()

    fun storageItems(owner: String, worldIds: Collection<String> = emptyList()): List<StorageItem> =
        if (worldIds.isEmpty()) emptyList() else documents.storageItems(owner, worldIds)

    /** 작품 생성 보상: 문서가 없는 빈 세계관만 지운다. */
    fun deleteIfOrphan(id: String) {
        if (documents.existsByWorldId(id)) return
        worlds.findById(id).ifPresent { worlds.delete(it) }
    }

    fun read(ctx: LegacyWorldContext): WorldResponse = view(load(ctx))

    fun publicRead(ctx: LegacyWorldContext, episode: Int): ReadingWorldResponse {
        checkContent(episode > 0 && ctx.readerEpisodeOk, 404, "공개된 회차를 찾을 수 없어요.")
        val l = load(ctx)
        return ReadingWorldResponse(ctx.workId, episode, readingDocuments(l, episode, public = true))
    }

    fun followingSettings(ctx: LegacyWorldContext): List<Pair<SettingPayload, ai.storyfork.world.legacy.service.dto.ReadingDocumentResponse>> {
        val l = load(ctx)
        if (l.state.mode != "following" || ctx.sourceEpisode == null || ctx.sourceDeleted) return emptyList()
        val shown = effective(l).associateBy { it.id }.values.filter { it.visibility == "public" }
        val world = ctx.sourceWorldId!!
        val ids = shown.map { it.id }.toSet()
        val details = readingDetails.findAllById(shown.map { settingVersionId(world, it.id, it.versionId) })
            .associateBy { it.settingVersionId }
        return shown.map {
            it.toPayload() to toReadingResponse(
                it, details[settingVersionId(world, it.id, it.versionId)], ctx.sourceEpisode, ids, ctx.sourceEpisode,
            )
        }
    }

    fun history(ctx: LegacyWorldContext): SettingListResponse {
        val loaded = load(ctx)
        if (loaded.state.mode == "following" && (ctx.sourceWorldId == null || ctx.sourceDeleted)) {
            return SettingListResponse(emptyList())
        }
        return SettingListResponse(effective(loaded).map { it.toPayload() })
    }

    fun saveDraft(ctx: LegacyWorldContext, sid: String, data: SettingRequest): LegacyWorldWriteResult {
        val l = load(ctx)
        revision(l, data.revision)
        requireEditable(l, sid)
        validateSetting(data.setting.toDomain())
        val before = view(l)
        checkContent(data.sourceToken == before.sourceToken, 409, "참조 원본 설정이 변경됐어요. 다시 불러와 주세요.")
        checkContent(sid == "new" || effective(l).any { it.id == sid } || sid in l.state.drafts, 404, "설정을 찾을 수 없어요.")
        detach(l)
        // 새 설정 id는 (세계관, 다음 revision)으로 정한다. Content 효과 단계가 실패해 같은 문맥으로 다시 오면 같은 id다(N4).
        val setting = data.setting.toDomain().copy(id = if (sid == "new") contentKey("legacy-setting", ownedWorld(l), (l.state.revision + 1).toString()) else sid, versionId = "")
        l.state.drafts[setting.id] = setting
        l.state.revision++
        val effects = persist(l)
        return LegacyWorldWriteResult(view(load(ctx.copy(mode = l.state.mode, forkRevision = l.state.revision))), effects)
    }

    fun commit(ctx: LegacyWorldContext, sid: String, expected: Int): LegacyWorldWriteResult {
        val l = load(ctx)
        revision(l, expected)
        val setting = l.state.drafts[sid] ?: throw ContentFailure(409, "설정 초안을 먼저 저장해 주세요.")
        requireEditable(l, sid)
        append(l, setting)
        val effects = persist(l)
        return LegacyWorldWriteResult(view(load(ctx.copy(mode = l.state.mode, forkRevision = l.state.revision))), effects)
    }

    fun revert(ctx: LegacyWorldContext, sid: String, data: RevertRequest): LegacyWorldWriteResult {
        val l = load(ctx)
        revision(l, data.revision)
        checkContent(l.state.drafts.isEmpty(), 409, "작성 중인 설정 초안을 먼저 확정해 주세요.")
        val setting = effective(l).find { it.id == sid && it.versionId == data.versionId && it.content.isNotEmpty() }
            ?: throw ContentFailure(404, "설정 버전을 찾을 수 없어요.")
        requireEditable(l, sid)
        detach(l)
        append(l, setting)
        val effects = persist(l)
        return LegacyWorldWriteResult(view(load(ctx.copy(mode = l.state.mode, forkRevision = l.state.revision))), effects)
    }

    fun applySourceChange(ctx: LegacyWorldContext, data: ChangeRequest): LegacyWorldWriteResult {
        val l = load(ctx)
        revision(l, data.revision)
        val change = view(l).changes.find { it.id == data.changeId }
            ?: throw ContentFailure(409, "원본 변경이 달라졌어요. 알림을 다시 확인해 주세요.")
        checkContent(change.decision != "apply", 409, "이미 반영한 변경이에요. 버전 복원을 이용해 주세요.")
        if (data.decision == "apply") {
            requireEditable(l, change.settingId, copySource = true)
            checkContent(l.state.drafts.isEmpty(), 409, "설정 초안을 먼저 확정해 주세요.")
            append(
                l,
                (change.after ?: change.before!!.copy(visibility = "private", content = "원본 공개 범위에서 제외됨")).toDomain(),
                key = "source-change:" + change.id,
            )
        } else l.state.revision++
        val effects = persist(l)
        return LegacyWorldWriteResult(view(load(ctx.copy(mode = l.state.mode, forkRevision = l.state.revision))), effects)
    }

    fun snapshot(ctx: LegacyWorldContext, number: Int): WorldSnapshotResult {
        val l = load(ctx)
        val world = if (l.state.mode == "following") ctx.sourceWorldId!! else ownedWorld(l)
        // work_world_history는 Content 표라 id는 Content가 채운다.
        return WorldSnapshotResult(
            world, "",
            selectSettings(effective(l), number).map { it.toPayload() },
        )
    }

    fun readVersions(versionIds: List<String>, scopeWork: String, episodes: Map<String, ai.storyfork.world.legacy.service.dto.EpisodeBound>): SettingListResponse =
        SettingListResponse(readRows(versions.findAllById(versionIds).sortedBy { it.revisionNo }, scopeWork, episodes).map { it.toPayload() })

    fun sourceSnapshots(ctx: LegacyWorldContext): SourceSnapshotsResult {
        val l = load(ctx)
        val basis = ctx.sourceEpisode ?: throw ContentFailure(409, "원작이 없는 작품이에요.")
        return SourceSnapshotsResult(
            ctx.sourceWorldId!!,
            l.state.sourceSnapshot.map { it.toPayload() },
            selectSettings(l.sourceHistory, basis, true).map { it.toPayload() },
        )
    }

    private fun readingDocuments(l: Loaded, episode: Int, public: Boolean) =
        if (l.state.mode == "following" && (l.ctx.sourceWorldId == null || l.ctx.sourceDeleted)) emptyList()
        else {
            val selected = selectSettings(effective(l), episode, public)
            val world = if (l.state.mode == "following") l.ctx.sourceWorldId!! else ownedWorld(l)
            val details = readingDetails.findAllById(selected.map { settingVersionId(world, it.id, it.versionId) })
                .associateBy { it.settingVersionId }
            val visible = selected.filter { s ->
                details[settingVersionId(world, s.id, s.versionId)]?.eventEpisode?.let { it <= episode } ?: true
            }
            val ids = visible.map { it.id }.toSet()
            visible.map {
                toReadingResponse(
                    it, details[settingVersionId(world, it.id, it.versionId)], episode, ids,
                    if (l.state.mode == "following") l.ctx.sourceEpisode else null,
                )
            }
        }

    private fun load(ctx: LegacyWorldContext): Loaded {
        em.flush()
        val mode = ctx.mode
        val worldId = if (ctx.sourceWorkId == null) ctx.worldId else ctx.workId
        val world = worlds.findById(worldId).orElse(null)
        val state = WorldState(
            revision = if (mode == "following") ctx.forkRevision ?: 0 else world?.revision ?: 0,
            mode = mode,
        )
        if (mode != "following") {
            state.history = readHistory(worldId, ctx.workId, ctx.episodes).toMutableList()
            val docs = documents.findAllByWorldId(worldId).associateBy { it.id }
            drafts.findAllBySettingDocumentIdInOrderByEditOrder(docs.keys).forEach { d ->
                state.drafts[docs.getValue(d.settingDocumentId).logicalId] = Setting(
                    id = docs.getValue(d.settingDocumentId).logicalId, name = d.name, content = d.content,
                    category = d.categoryId, tags = d.tags, visibility = d.visibilityStatus,
                    fromEpisode = d.fromEpisode, toEpisode = d.toEpisode, knownBy = d.knownBy, evidence = d.evidence,
                )
            }
        }
        val sourceHistory =
            if (ctx.sourceWorldId == null) emptyList()
            else readHistory(ctx.sourceWorldId, ctx.sourceWorkId!!, ctx.episodes)
        val basis = if (ctx.sourceEpisode != null && ctx.sourceVersion != null)
            BasisResponse(ctx.sourceEpisode, ctx.sourceVersion, ctx.basisSettings) else null
        if (ctx.sourceSnapshotVersionIds.isNotEmpty() && ctx.sourceWorkId != null) {
            state.sourceSnapshot = readRows(
                versions.findAllById(ctx.sourceSnapshotVersionIds).sortedBy { it.revisionNo },
                ctx.sourceWorkId, ctx.episodes,
            )
        }
        state.decisions.putAll(ctx.decisions)
        return Loaded(ctx, state, basis, sourceHistory)
    }

    private fun readHistory(world: String, scopeWork: String, episodes: Map<String, ai.storyfork.world.legacy.service.dto.EpisodeBound>) =
        readRows(versions.findAllBySettingDocumentIdInOrderByRevisionNo(documents.findAllByWorldId(world).map { it.id }), scopeWork, episodes)

    private fun readRows(
        rows: List<SettingVersionEntity>,
        scopeWork: String,
        episodes: Map<String, ai.storyfork.world.legacy.service.dto.EpisodeBound>,
    ): List<Setting> {
        if (rows.isEmpty()) return emptyList()
        val docs = documents.findAllById(rows.map { it.settingDocumentId }).associateBy { it.id }
        val policies = visibility.findAllById(rows.mapNotNull { it.visibilityHistoryId }).associateBy { it.id }
        val policyRanges = ranges.findAllByVisibilityHistoryIdIn(policies.keys)
        val localRanges = policyRanges.filter { episodes[it.startEpisodeId]?.workId == scopeWork }.groupBy { it.visibilityHistoryId }
        val tagLinks = versionTags.findAllBySettingVersionIdInOrderByPosition(rows.map { it.id }).groupBy { it.settingVersionId }
        val tagById = tags.findAllById(tagLinks.values.flatten().map { it.settingTagId }).associateBy { it.id }
        val known = knowledge.findAllBySettingVersionIdInOrderByPositionAscCharacterNameAsc(rows.map { it.id }).groupBy { it.settingVersionId }
        return rows.flatMap { v ->
            val doc = docs.getValue(v.settingDocumentId)
            val policy = policies[v.visibilityHistoryId] ?: throw ContentFailure(409, "설정 공개 정책이 누락됐어요.")
            val scoped = localRanges[policy.id].orEmpty().sortedBy { it.id }
            (if (scoped.isEmpty()) listOf<SettingVisibilityRangeEntity?>(null) else scoped).map { r ->
                Setting(
                    doc.logicalId, v.contentVersionId, v.name, v.content, v.categoryId,
                    tagLinks[v.id].orEmpty().sortedWith(
                        compareBy<SettingVersionTagEntity> { it.position }.thenBy { tagById.getValue(it.settingTagId).name },
                    ).map { tagById.getValue(it.settingTagId).name },
                    r?.visibility ?: policy.defaultVisibility,
                    r?.let { episodes.getValue(it.startEpisodeId).sequence } ?: 1,
                    r?.endEpisodeId?.let { episodes.getValue(it).sequence },
                    known[v.id].orEmpty().map { it.characterName }, v.evidence,
                )
            }
        }
    }

    private fun effective(l: Loaded): List<Setting> =
        if (l.state.mode == "following") followingHistory(l.sourceHistory, l.ctx.sourceEpisode!!) else l.state.history.toList()

    private fun detach(l: Loaded) {
        if (l.state.mode != "following") return
        l.state.history = effective(l).toMutableList()
        l.state.sourceSnapshot = selectSettings(l.sourceHistory, l.ctx.sourceEpisode!!, true)
        l.state.mode = "independent"
    }

    /**
     * 버전 id는 (세계관, 설정, [key])로 정한다. 기본 key는 다음 revision, 원본 변경 반영은 변경 id다.
     * 그래서 World 쓰기 뒤 Content 단계가 실패해 같은 문맥으로 다시 써도 새 버전이 생기지 않는다(N4).
     */
    private fun append(l: Loaded, setting: Setting, key: String = (l.state.revision + 1).toString()) {
        l.state.history.add(setting.copy(versionId = contentKey("legacy-setting-version", ownedWorld(l), setting.id, key)))
        l.state.drafts.remove(setting.id)
        l.state.revision++
    }

    private fun revision(l: Loaded, expected: Int) =
        checkContent(l.state.revision == expected, 409, "설정집이 변경됐어요. 최신 데이터를 불러와 주세요.")

    private fun requireEditable(l: Loaded, sid: String, copySource: Boolean = false) {
        val world = if (l.state.mode == "following") l.ctx.sourceWorldId!! else ownedWorld(l)
        val affected = effective(l).filter { l.state.mode == "following" || it.id == sid }
        val ids = affected.map { settingVersionId(world, it.id, it.versionId) } +
            (if (copySource && l.ctx.sourceWorldId != null)
                l.sourceHistory.filter { it.id == sid }.map { settingVersionId(l.ctx.sourceWorldId, it.id, it.versionId) }
            else emptyList())
        if (ids.isNotEmpty())
            checkContent(readingDetails.findAllById(ids.distinct()).isEmpty(), 409, "구조화된 wiki 설정은 현재 읽기 전용이에요. 기존 내용은 변경하지 않았어요.")
    }

    private fun ownedWorld(l: Loaded) = if (l.ctx.sourceWorkId == null) l.ctx.worldId else l.ctx.workId

    private fun view(l: Loaded): WorldResponse {
        val h = effective(l)
        val before = l.state.sourceSnapshot.associateBy { it.id }
        val after = l.ctx.sourceEpisode?.let { selectSettings(l.sourceHistory, it, true) }.orEmpty().associateBy { it.id }
        val changes = if (l.state.mode != "independent") emptyList() else (before.keys + after.keys).sorted().mapNotNull { id ->
            val a = before[id]
            val b = after[id]
            if (a == b) null else {
                val token = settingsToken(listOfNotNull(a, b))
                WorldChangeResponse(token, id, a?.toPayload(), b?.toPayload(), l.state.decisions[token] ?: "pending")
            }
        }
        return WorldResponse(
            l.ctx.workId, l.ctx.title + " 설정집", l.state.revision, l.state.mode, l.basis,
            l.state.drafts.values.lastOrNull()?.toPayload(), l.state.drafts.values.map { it.toPayload() },
            h.associateBy { it.id }.values.filter { it.content.isNotEmpty() }.map { it.toPayload() },
            h.map { it.toPayload() }, settingsToken(h), changes,
        )
    }

    private fun persist(l: Loaded): LegacyWorldContentEffects {
        val worldId = ownedWorld(l)
        val state = l.state
        val world = worlds.findById(worldId).orElse(null)
            ?: WorldEntity(id = worldId, ownerId = l.ctx.ownerId, name = l.ctx.title + " 설정집")
        world.revision = state.revision
        worlds.saveAndFlush(world)
        val all = (state.history + state.drafts.values).associateBy { it.id }
        all.values.forEach { s ->
            val id = settingDocumentId(worldId, s.id)
            if (!documents.existsById(id)) documents.saveAndFlush(SettingDocumentEntity(id = id, worldId = worldId, logicalId = s.id))
        }
        state.history.forEachIndexed { index, s ->
            val doc = settingDocumentId(worldId, s.id)
            val id = settingVersionId(worldId, s.id, s.versionId)
            if (!versions.existsById(id)) {
                val visibilityId = contentKey("visibility", id)
                visibility.saveAndFlush(
                    SettingVisibilityHistoryEntity(id = visibilityId, settingDocumentId = doc, revisionNo = index, defaultVisibility = "private"),
                )
                val first = l.ctx.episodeIds[s.fromEpisode]
                    ?: throw ContentFailure(409, "설정 회차 범위에 맞는 회차가 없어요.")
                val last = s.toEpisode?.let {
                    l.ctx.episodeIds[it] ?: throw ContentFailure(409, "설정 회차 범위에 맞는 회차가 없어요.")
                }
                ranges.saveAndFlush(
                    SettingVisibilityRangeEntity(
                        id = contentKey("range", id), visibilityHistoryId = visibilityId,
                        startEpisodeId = first, endEpisodeId = last, visibility = s.visibility,
                    ),
                )
                versions.saveAndFlush(
                    SettingVersionEntity(
                        id = id, settingDocumentId = doc, contentVersionId = s.versionId, revisionNo = index,
                        name = s.name, categoryId = s.category, content = s.content, evidence = s.evidence,
                        visibilityHistoryId = visibilityId,
                    ),
                )
                s.knownBy.forEachIndexed { position, name ->
                    knowledge.save(SettingKnowledgeScopeEntity(settingVersionId = id, characterName = name, position = position))
                }
                s.tags.forEachIndexed { position, tag ->
                    val tagId = contentKey("tag", l.ctx.ownerId, tag)
                    if (!tags.existsById(tagId)) tags.saveAndFlush(SettingTagEntity(id = tagId, ownerId = l.ctx.ownerId, name = tag))
                    versionTags.save(SettingVersionTagEntity(settingVersionId = id, settingTagId = tagId, position = position))
                }
            }
        }
        em.flush()
        state.history.associateBy { it.id }.values.forEach { s ->
            val doc = settingDocumentId(worldId, s.id)
            val wanted = s.tags.map { contentKey("tag", l.ctx.ownerId, it) }.toSet()
            val old = documentTags.findAllBySettingDocumentId(doc)
            documentTags.deleteAll(old.filter { it.settingTagId !in wanted })
            val existing = old.map { it.settingTagId }.toSet()
            wanted.filter { it !in existing }.forEach {
                documentTags.save(SettingDocumentTagEntity(settingDocumentId = doc, settingTagId = it))
            }
            if (l.ctx.sourceWorldId != null && !origins.existsById(doc)) {
                val origin = settingVersionId(l.ctx.sourceWorldId, s.id, s.versionId)
                if (versions.existsById(origin)) origins.save(SettingOriginEntity(settingDocumentId = doc, sourceSettingVersionId = origin))
            }
        }
        val docs = documents.findAllByWorldId(worldId).associateBy { it.id }
        val oldDrafts = drafts.findAllBySettingDocumentIdInOrderByEditOrder(docs.keys).associateBy { it.settingDocumentId }
        drafts.deleteAll(oldDrafts.values.filter { docs.getValue(it.settingDocumentId).logicalId !in state.drafts })
        state.drafts.values.forEachIndexed { index, s ->
            val doc = settingDocumentId(worldId, s.id)
            val d = oldDrafts[doc] ?: SettingDraftEntity(settingDocumentId = doc)
            d.name = s.name; d.categoryId = s.category; d.content = s.content
            d.fromEpisode = s.fromEpisode; d.toEpisode = s.toEpisode; d.visibilityStatus = s.visibility
            d.knownBy = s.knownBy; d.tags = s.tags; d.evidence = s.evidence; d.editOrder = index
            d.editRevision = state.revision
            d.updatedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS)
            drafts.save(d)
        }
        em.flush()
        val sourceSettings = if (l.ctx.sourceWorldId != null && state.mode == "independent") {
            state.sourceSnapshot.map {
                LegacySourceSettingRef(
                    settingDocumentId = settingDocumentId(l.ctx.sourceWorldId, it.id),
                    settingVersionId = settingVersionId(l.ctx.sourceWorldId, it.id, it.versionId),
                )
            }
        } else emptyList()
        return LegacyWorldContentEffects(
            workWorldId = worldId,
            forkRevision = if (l.ctx.sourceWorkId != null) state.revision else null,
            forkMode = if (l.ctx.sourceWorkId != null) state.mode else null,
            detached = state.mode == "independent" && l.ctx.mode == "following",
            sourceSettings = sourceSettings,
        )
    }
}
