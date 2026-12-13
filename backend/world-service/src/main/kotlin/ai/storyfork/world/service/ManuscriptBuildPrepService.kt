package ai.storyfork.world.service

import ai.storyfork.world.studio.entity.ManuscriptBuildJob
import ai.storyfork.world.studio.repository.ManuscriptBuildJobRepository
import ai.storyfork.world.studio.repository.ManuscriptBuildLoadStepRepository
import ai.storyfork.world.studio.repository.ManuscriptBuildResultRepository
import ai.storyfork.world.studio.repository.SettingCardRepository
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldRelationshipStateRepository
import java.time.Instant
import java.util.UUID
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Content 전처리 오케스트레이션이 쓰는 구축 상태 묶음(계약 §4·D5). */
@Service
class ManuscriptBuildPrepService(
    private val jobs: ManuscriptBuildJobRepository,
    private val steps: ManuscriptBuildLoadStepRepository,
    private val worlds: StudioWorldRepository,
    private val cards: SettingCardRepository,
    private val states: WorldRelationshipStateRepository,
    private val results: ManuscriptBuildResultRepository,
) {
    data class VersionRef(val number: Int, val versionId: String?)
    data class WorldPrep(
        val open: Boolean,
        val reflectedVersions: List<VersionRef>,
        val failedUpdateVersions: List<VersionRef>,
    )
    data class PrepSnapshot(
        val versions: List<VersionRef>,
        val status: String,
        val expiredLease: Boolean,
        val done: Int,
        val failedEpisodes: List<Int>,
        val failureCode: String?,
    )
    data class PrepJobPage(val ids: List<String>, val total: Long)
    data class FailedJob(
        val id: String,
        val worldId: UUID?,
        val failedReason: String?,
        val done: Int,
        val total: Int,
        val failedEpisodes: List<Int>,
    )

    @Transactional(transactionManager = "worldStudioTransactionManager", readOnly = true)
    fun worldPrep(work: String, world: UUID): WorldPrep {
        val open = jobs.countOpen(world) > 0
        val reflected = jobs.completedBuilds(work, world).flatMap(::manifestVersions)
        val failed = jobs.failedUpdates(work, world).flatMap(::manifestVersions)
        return WorldPrep(open, reflected, failed)
    }

    @Transactional(transactionManager = "worldStudioTransactionManager", readOnly = true)
    fun snapshot(id: String, work: String, owner: String): PrepSnapshot? {
        val job = jobs.snapshot(UUID.fromString(id), work, UUID.fromString(owner)) ?: return null
        val expired = job.status == "running" && job.deadline != null && !job.deadline!!.isAfter(Instant.now())
        val versions = manifestVersions(job)
        val extracted = results.findAllByJobIdOrderByEpisode(job.id).filter { it.kind == "extraction" }.map { it.episode }.toSet()
        val missing = if (job.status == "failed") versions.map { it.number }.filter { it !in extracted }.sorted() else emptyList()
        return PrepSnapshot(versions, job.status, expired, extracted.size, missing, job.failureCode)
    }

    /** failed·만료 running만 queued로 돌린다. 이미 queued면 멱등 성공(Content 재시도 수렴). */
    @Transactional(transactionManager = "worldStudioTransactionManager")
    fun requeue(id: String): Boolean {
        val uuid = UUID.fromString(id)
        if (jobs.requeueSnapshot(uuid) == 1) return true
        return jobs.findById(uuid).orElse(null)?.status == "queued"
    }

    @Transactional(transactionManager = "worldStudioTransactionManager", readOnly = true)
    fun requestKeyExists(work: String, key: String): Boolean = jobs.requestKeyExists(work, key)

    @Transactional(transactionManager = "worldStudioTransactionManager", readOnly = true)
    fun prepJobs(statuses: Collection<String>?, page: Int, size: Int): PrepJobPage {
        val request = PageRequest.of(page, size, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"))
        val found = if (statuses.isNullOrEmpty()) jobs.prepJobIds(request) else jobs.prepJobIdsByStatus(statuses, request)
        return PrepJobPage(found.content.map { it.toString() }, found.totalElements)
    }

    /**
     * Content가 실패한 전처리 작업 요약을 넘기면 worldstudio 쪽 조건을 한 트랜잭션에서 본다.
     * 옛 JPQL `requiresLoadReview`의 ManuscriptBuild·StudioWorld 분기다.
     */
    @Transactional(transactionManager = "worldStudioTransactionManager", readOnly = true)
    fun requiresLoadReview(workWorldStudioId: UUID?, failed: List<FailedJob>): Boolean {
        if (failed.isEmpty()) return false
        for (job in failed) {
            val buildId = runCatching { UUID.fromString(job.id) }.getOrNull()
            val row = buildId?.let { jobs.findById(it).orElse(null) }
            if (row != null) {
                if (row.status in listOf("loading", "unknown", "completed")) return true
                if (steps.existsByJobId(row.id)) return true
            } else {
                val legacySkip = (job.failedReason.orEmpty() == "전처리 로직 미구현" && job.done == 0 && job.total > 0) ||
                    (job.failedReason.orEmpty() == "회차 추출에 실패했어요." && job.failedEpisodes.isNotEmpty())
                if (!legacySkip) return true
                val targets = listOfNotNull(job.worldId, workWorldStudioId).distinct()
                for (worldId in targets) {
                    val world = worlds.findById(worldId).orElse(null) ?: continue
                    if (cards.countByWorldId(world.id) > 0) return true
                    val state = states.findById(world.id).orElse(null)
                    if (state == null || !(state.completed && state.graphVersion == 0L)) return true
                }
                if (job.worldId != null && worlds.findById(job.worldId).isEmpty) return true
            }
        }
        return false
    }

    private fun manifestVersions(row: ManuscriptBuildJob): List<VersionRef> =
        (row.manifest.getValue("episodes") as List<*>).map {
            val episode = it as Map<*, *>
            val versionId = (episode["versionId"] as? String)?.takeIf { id -> id.isNotBlank() }
            VersionRef((episode["number"] as Number).toInt(), versionId)
        }
}
