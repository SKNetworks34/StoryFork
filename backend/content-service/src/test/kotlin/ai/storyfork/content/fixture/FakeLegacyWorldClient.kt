package ai.storyfork.content.fixture

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content._common.exception.checkContent
import ai.storyfork.content._common.helper.contentKey
import ai.storyfork.content._common.helper.settingDocumentId
import ai.storyfork.content._common.helper.settingVersionId
import ai.storyfork.content.episode_version.service.dto.RevertRequest
import ai.storyfork.content.fork.service.dto.ChangeRequest
import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.world.domain.Setting
import ai.storyfork.content.world.domain.selectSettings
import ai.storyfork.content.world.service.dto.BasisResponse
import ai.storyfork.content.world.service.dto.LegacySourceSettingRef
import ai.storyfork.content.world.service.dto.LegacyWorldContentEffects
import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.LegacyWorldWriteResult
import ai.storyfork.content.world.service.dto.ReadingDocumentResponse
import ai.storyfork.content.world.service.dto.ReadingWorldResponse
import ai.storyfork.content.world.service.dto.SettingListResponse
import ai.storyfork.content.world.service.dto.SettingPayload
import ai.storyfork.content.world.service.dto.SettingRequest
import ai.storyfork.content.world.service.dto.SourceSnapshotsResult
import ai.storyfork.content.world.service.dto.WorldChangeResponse
import ai.storyfork.content.world.service.dto.WorldCheckpointResponse
import ai.storyfork.content.world.service.dto.WorldCheckpointSummary
import ai.storyfork.content.world.service.dto.WorldResponse
import ai.storyfork.content.world.service.dto.WorldSnapshotResult
import ai.storyfork.content.world.service.dto.toDomain
import ai.storyfork.content.world.service.dto.toPayload
import ai.storyfork.content.worldclient.LegacyWorldClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Content 통합 테스트용 옛 설정집 대역. CI에 World 프로세스를 띄우지 않는다(운영 코드 fallback 없음).
 * World `legacy/service/WorldService`의 규칙만 메모리로 따른다: 초안·확정·복원, 따라가는 Fork의 원작 설정(기준 회차까지),
 * 첫 수정 때 분리, 원작 변경 반영·거절, 그리고 **저장하는 설정 범위의 회차가 [LegacyWorldContext.episodeIds]에 있어야 한다**(없으면 409).
 */
class FakeLegacyWorldClient : LegacyWorldClient {
    private class Book(var revision: Int = 0, val history: MutableList<Setting> = mutableListOf(), val drafts: LinkedHashMap<String, Setting> = LinkedHashMap())
    private class Loaded(val ctx: LegacyWorldContext, var mode: String, var revision: Int, var history: MutableList<Setting>,
        val drafts: LinkedHashMap<String, Setting>, val source: List<Setting>, var snapshot: List<Setting>)

    private val worlds = ConcurrentHashMap<String, Pair<String, String>>() // id -> owner, name
    private val books = ConcurrentHashMap<String, Book>()
    private val versions = ConcurrentHashMap<String, Setting>() // settingVersionId -> setting
    private val episodeRefs = ConcurrentHashMap.newKeySet<String>()

    override fun ensure(id: String, ownerId: String, name: String) {
        worlds.putIfAbsent(id, ownerId to name)
    }

    override fun deleteIfOrphan(id: String) {
        val book = books[id]
        if (book == null || (book.history.isEmpty() && book.drafts.isEmpty())) worlds.remove(id)
    }

    override fun read(ctx: LegacyWorldContext): WorldResponse = view(load(ctx))

    override fun publicRead(ctx: LegacyWorldContext, episode: Int): ReadingWorldResponse {
        checkContent(episode > 0 && ctx.readerEpisodeOk, 404, "공개된 회차를 찾을 수 없어요.")
        val l = load(ctx)
        val docs = if (hidden(l)) emptyList() else selectSettings(effective(l), episode, public = true).map { reading(it, episode) }
        return ReadingWorldResponse(ctx.workId, episode, docs)
    }

    override fun history(ctx: LegacyWorldContext): SettingListResponse {
        val l = load(ctx)
        return SettingListResponse(if (hidden(l)) emptyList() else effective(l).map { it.toPayload() })
    }

    override fun followingSettings(ctx: LegacyWorldContext): List<Pair<SettingPayload, ReadingDocumentResponse>> {
        val l = load(ctx)
        if (l.mode != "following" || ctx.sourceEpisode == null || ctx.sourceDeleted) return emptyList()
        return effective(l).associateBy { it.id }.values.filter { it.visibility == "public" }
            .map { it.toPayload() to reading(it, ctx.sourceEpisode) }
    }

    override fun saveDraft(ctx: LegacyWorldContext, sid: String, data: SettingRequest): LegacyWorldWriteResult = write(ctx) { l ->
        revision(l, data.revision)
        checkContent(data.sourceToken == token(effective(l)), 409, "참조 원본 설정이 변경됐어요. 다시 불러와 주세요.")
        checkContent(sid == "new" || effective(l).any { it.id == sid } || sid in l.drafts, 404, "설정을 찾을 수 없어요.")
        detach(l)
        val setting = data.setting.toDomain().copy(id = if (sid == "new") contentKey("fake-setting", owned(ctx), (l.revision + 1).toString()) else sid, versionId = "")
        l.drafts[setting.id] = setting
        l.revision++
    }

    override fun commit(ctx: LegacyWorldContext, sid: String, revision: Int): LegacyWorldWriteResult = write(ctx) { l ->
        revision(l, revision)
        val setting = l.drafts[sid] ?: throw ContentFailure(409, "설정 초안을 먼저 저장해 주세요.")
        append(l, setting)
    }

    override fun revert(ctx: LegacyWorldContext, sid: String, data: RevertRequest): LegacyWorldWriteResult = write(ctx) { l ->
        revision(l, data.revision)
        checkContent(l.drafts.isEmpty(), 409, "작성 중인 설정 초안을 먼저 확정해 주세요.")
        val setting = effective(l).find { it.id == sid && it.versionId == data.versionId && it.content.isNotEmpty() }
            ?: throw ContentFailure(404, "설정 버전을 찾을 수 없어요.")
        detach(l)
        append(l, setting)
    }

    override fun applySourceChange(ctx: LegacyWorldContext, data: ChangeRequest): LegacyWorldWriteResult = write(ctx) { l ->
        revision(l, data.revision)
        val change = changes(l).find { it.id == data.changeId } ?: throw ContentFailure(409, "원본 변경이 달라졌어요. 알림을 다시 확인해 주세요.")
        checkContent(change.decision != "apply", 409, "이미 반영한 변경이에요. 버전 복원을 이용해 주세요.")
        if (data.decision == "apply") {
            checkContent(l.drafts.isEmpty(), 409, "설정 초안을 먼저 확정해 주세요.")
            append(l, (change.after ?: change.before!!.copy(visibility = "private", content = "원본 공개 범위에서 제외됨")).toDomain())
        } else l.revision++
    }

    override fun snapshot(ctx: LegacyWorldContext, number: Int): WorldSnapshotResult {
        val l = load(ctx)
        val world = if (l.mode == "following") ctx.sourceWorldId!! else owned(ctx)
        return WorldSnapshotResult(world, "", selectSettings(effective(l), number).map { it.toPayload() })
    }

    override fun sourceSnapshots(ctx: LegacyWorldContext): SourceSnapshotsResult {
        val l = load(ctx)
        val basis = ctx.sourceEpisode ?: throw ContentFailure(409, "원작이 없는 작품이에요.")
        return SourceSnapshotsResult(ctx.sourceWorldId!!, l.snapshot.map { it.toPayload() }, selectSettings(l.source, basis, true).map { it.toPayload() })
    }

    override fun readVersions(versionIds: List<String>, scopeWork: String, episodes: Map<String, LegacyWorldContext.EpisodeBound>): SettingListResponse =
        SettingListResponse(versionIds.mapNotNull { versions[it]?.toPayload() })

    override fun createCheckpoint(ctx: LegacyWorldContext): WorldCheckpointResponse =
        WorldCheckpointResponse(java.util.UUID.randomUUID().toString(), java.time.Instant.EPOCH.toString(), emptyList())

    override fun listCheckpoints(workId: String): List<WorldCheckpointSummary> = emptyList()

    override fun readCheckpoint(workId: String, id: String): WorldCheckpointResponse =
        WorldCheckpointResponse(id, java.time.Instant.EPOCH.toString(), emptyList())

    override fun hasDocument(worldId: String, logicalId: String): Boolean =
        books[worldId]?.let { b -> b.history.any { it.id == logicalId } || logicalId in b.drafts } == true

    override fun referencedEpisodes(episodeIds: Collection<String>): Set<String> = episodeIds.filter { it in episodeRefs }.toSet()

    /** World 쿼리처럼 소유자의, Content가 넘긴 세계관의 문서(초안 또는 최신 버전)만 센다. */
    override fun storageItems(owner: String, worldIds: Collection<String>): List<StorageItem> =
        worldIds.flatMap { id ->
            val world = worlds[id]?.takeIf { it.first == owner } ?: return@flatMap emptyList()
            val book = books[id] ?: return@flatMap emptyList()
            (book.history.associateBy { it.id } + book.drafts).values.map {
                StorageItem("document:${settingDocumentId(id, it.id)}", "setting", it.name, world.second, it.content.toByteArray().size.toLong())
            }
        }

    private fun owned(ctx: LegacyWorldContext) = if (ctx.sourceWorkId == null) ctx.worldId else ctx.workId

    private fun load(ctx: LegacyWorldContext): Loaded {
        val book = books[owned(ctx)] ?: Book()
        val following = ctx.mode == "following"
        val source = ctx.sourceWorldId?.let { books[it]?.history?.toList() }.orEmpty()
        return Loaded(
            ctx, ctx.mode, if (following) ctx.forkRevision ?: 0 else book.revision,
            if (following) mutableListOf() else book.history.toMutableList(),
            if (following) LinkedHashMap() else LinkedHashMap(book.drafts), source,
            ctx.sourceSnapshotVersionIds.mapNotNull { versions[it] },
        )
    }

    private fun hidden(l: Loaded) = l.mode == "following" && (l.ctx.sourceWorldId == null || l.ctx.sourceDeleted)

    /** World `followingHistory`: 기준 회차까지 공개된 버전만, 그 밖의 버전은 내용을 가린다. */
    private fun effective(l: Loaded): List<Setting> {
        if (l.mode != "following") return l.history.toList()
        val basis = l.ctx.sourceEpisode!!
        val allowed = (1..basis).flatMap { selectSettings(l.source, it, true) }
        val ids = allowed.map { it.id }.toSet()
        val shown = allowed.map { it.versionId }.toSet()
        return l.source.filter { it.fromEpisode <= basis && (it.versionId in shown || it.id in ids) }.map {
            if (it.versionId in shown) it else it.copy(name = "공개 범위에서 제외", content = "", tags = emptyList(), knownBy = emptyList(), evidence = "", visibility = "private")
        }
    }

    private fun detach(l: Loaded) {
        if (l.mode != "following") return
        l.history = effective(l).toMutableList()
        l.snapshot = selectSettings(l.source, l.ctx.sourceEpisode!!, true)
        l.mode = "independent"
    }

    private fun append(l: Loaded, setting: Setting) {
        l.history.add(setting.copy(versionId = contentKey("fake-version", owned(l.ctx), setting.id, (l.revision + 1).toString())))
        l.drafts.remove(setting.id)
        l.revision++
    }

    private fun revision(l: Loaded, expected: Int) = checkContent(l.revision == expected, 409, "설정집이 변경됐어요. 최신 데이터를 불러와 주세요.")

    private fun write(ctx: LegacyWorldContext, change: (Loaded) -> Unit): LegacyWorldWriteResult = synchronized(this) {
        val l = load(ctx)
        change(l)
        val world = owned(ctx)
        // World persist와 같은 검사: 새로 저장하는 버전의 시작·끝 회차는 이 작품 회차여야 한다.
        val fresh = l.history.filter { !versions.containsKey(settingVersionId(world, it.id, it.versionId)) }
        val refs = fresh.flatMap { s ->
            listOfNotNull(s.fromEpisode, s.toEpisode).map { ctx.episodeIds[it] ?: throw ContentFailure(409, "설정 회차 범위에 맞는 회차가 없어요.") }
        }
        episodeRefs.addAll(refs)
        fresh.forEach { versions[settingVersionId(world, it.id, it.versionId)] = it }
        books[world] = Book(l.revision, l.history.toMutableList(), LinkedHashMap(l.drafts))
        worlds.putIfAbsent(world, ctx.ownerId to ctx.title + " 설정집")
        val forked = ctx.sourceWorkId != null
        val effects = LegacyWorldContentEffects(
            workWorldId = world,
            forkRevision = if (forked) l.revision else null,
            forkMode = if (forked) l.mode else null,
            detached = l.mode == "independent" && ctx.mode == "following",
            sourceSettings = if (forked && l.mode == "independent") l.snapshot.map {
                LegacySourceSettingRef(settingDocumentId(ctx.sourceWorldId!!, it.id), settingVersionId(ctx.sourceWorldId, it.id, it.versionId))
            } else emptyList(),
        )
        LegacyWorldWriteResult(view(load(ctx.copy(mode = l.mode, forkRevision = l.revision))), effects)
    }

    private fun token(history: List<Setting>) = history.hashCode().toString()

    private fun changes(l: Loaded): List<WorldChangeResponse> {
        if (l.mode != "independent") return emptyList()
        val before = l.snapshot.associateBy { it.id }
        val after = l.ctx.sourceEpisode?.let { selectSettings(l.source, it, true) }.orEmpty().associateBy { it.id }
        return (before.keys + after.keys).sorted().mapNotNull { id ->
            val a = before[id]; val b = after[id]
            if (a == b) null else {
                val key = "$id:${a?.versionId}:${b?.versionId}"
                WorldChangeResponse(key, id, a?.toPayload(), b?.toPayload(), l.ctx.decisions[key] ?: "pending")
            }
        }
    }

    private fun view(l: Loaded): WorldResponse {
        val h = effective(l)
        val basis = if (l.ctx.sourceEpisode != null && l.ctx.sourceVersion != null) BasisResponse(l.ctx.sourceEpisode, l.ctx.sourceVersion, l.ctx.basisSettings) else null
        return WorldResponse(
            l.ctx.workId, l.ctx.title + " 설정집", l.revision, l.mode, basis,
            l.drafts.values.lastOrNull()?.toPayload(), l.drafts.values.map { it.toPayload() },
            h.associateBy { it.id }.values.filter { it.content.isNotEmpty() }.map { it.toPayload() },
            h.map { it.toPayload() }, token(h), changes(l),
        )
    }

    private fun reading(s: Setting, episode: Int?) = ReadingDocumentResponse(
        s.id, s.versionId, s.category, s.name, s.content,
        emptyList(), s.tags, emptyList(), "#7C8A9E", null, episode, null,
        emptyList(), emptyList(), emptyList(),
    )
}
