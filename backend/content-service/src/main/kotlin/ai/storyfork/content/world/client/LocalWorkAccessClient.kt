package ai.storyfork.content.world.client

import ai.storyfork.content.attachment.repository.ContentImageRepository
import ai.storyfork.content.episode.repository.EpisodeCurrentRepository
import ai.storyfork.content.episode.service.EpisodeService
import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.episode_version.repository.EpisodeVersionRepository
import ai.storyfork.content.publication.repository.PublicationEventRepository
import ai.storyfork.content.publication.service.PublicationService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.repository.GenreRepository
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.world.client.dto.PublishedBuildEpisode
import ai.storyfork.content.world.client.dto.SampleWorldReservation
import ai.storyfork.content.world.service.WorldService
import ai.storyfork.content._common.exception.ContentFailure
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import java.util.UUID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class LocalWorkAccessClient(
    private val access: WorkAccessService,
    private val works: WorkRepository,
    private val publication: PublicationService,
    private val episodes: EpisodeService,
    private val genres: GenreRepository,
    private val current: EpisodeCurrentRepository,
    private val versions: EpisodeVersionRepository,
    private val publications: PublicationEventRepository,
    private val images: ContentImageRepository,
    private val legacyWorlds: WorldService,
) : WorkAccessClient {
    @PersistenceContext(unitName = "content")
    private lateinit var em: EntityManager

    override fun get(id: String): WorkAccessResult = access.get(id)
    override fun own(id: String, owner: String): WorkAccessResult = access.own(id, owner)
    override fun worldStudioId(workId: String): UUID? = works.findById(workId).orElse(null)?.worldStudioId
    override fun recordSampleWorldLink(workId: String, worldId: UUID) {
        val row = works.findById(workId).orElseThrow()
        row.worldStudioId = worldId
        works.saveAndFlush(row)
    }
    @Suppress("UNCHECKED_CAST")
    override fun sampleWorldReservations(): List<SampleWorldReservation> =
        em.createNativeQuery("SELECT world_id, work_id, owner_id FROM sample_world_reservation")
            .resultList.map { row ->
                val cols = row as Array<*>
                SampleWorldReservation(cols[0] as UUID, cols[1] as String, cols[2] as String)
            }
    override fun lastPublishedOfPublicWorks(ids: Collection<String>): Map<String, Int> =
        if (ids.isEmpty()) emptyMap()
        else works.lastPublishedOfPublicWorks(ids).associate { it[0] as String to (it[1] as Number).toInt() }
    override fun publishedEpisodes(id: String): PublishedEpisodeListResponse =
        publication.publishedEpisodes(id)
    override fun list(id: String, owner: String, summary: Boolean): EpisodeListResponse =
        episodes.list(id, owner, summary)
    override fun existsByCodeAndActiveTrue(code: String): Boolean =
        genres.existsByCodeAndActiveTrue(code)
    override fun episodeIds(workId: String): Map<Int, String> =
        current.findAllByWorkIdOrderBySequence(workId).associate { it.sequence to it.id }
    override fun publishedBuildEpisodes(workId: String): List<PublishedBuildEpisode> {
        val rows = current.publishedVersions(workId)
        if (rows.isEmpty()) return emptyList()
        val bodies = versions.findAllById(rows.map { it.rowId }).associateBy { it.id }
        return rows.map { row ->
            val version = bodies.getValue(row.rowId)
            PublishedBuildEpisode(row.number, row.episodeId, row.rowId, row.versionId, version.title, version.content)
        }
    }
    override fun replacementContentVersions(workId: String, selected: Map<Int, String>): Map<Int, String> {
        val rows = current.publishedVersions(workId).filter { selected[it.number] == it.versionId }
        if (rows.isEmpty()) return emptyMap()
        val replaced = publications.findAllByEpisodeVersionIdInOrderByOccurredAtAscIdAsc(rows.map { it.rowId })
            .filter { it.outcome == "applied" && it.action in setOf("publish", "republish", "replace") }
            .groupBy { it.episodeVersionId }
            .filterValues { history -> history.first().action == "republish" || history.any { it.action == "replace" } }
            .keys
        return rows.filter { it.rowId in replaced }.associate { it.number to it.versionId }
    }
    override fun worksWithCover(workIds: Collection<String>): Set<String> =
        if (workIds.isEmpty()) emptySet() else images.workIdsWithCover(workIds).toSet()

    // own()의 PESSIMISTIC_WRITE 잠금과 episodeIds를 한 트랜잭션으로 고정한다(계약 §9.1). readOnly 금지.
    @Transactional(transactionManager = "contentTransactionManager")
    override fun manuscriptBuildSources(workId: String, owner: String): List<PublishedBuildEpisode> {
        val visible = list(workId, owner).items.dropLastWhile { it.versions.isEmpty() }
        if (visible.isEmpty()) throw ContentFailure(422, "저장한 회차가 있어야 세계관을 만들 수 있어요.")
        val ids = episodeIds(workId)
        return visible.map { episode ->
            if (episode.inherited) throw ContentFailure(422, "Fork로 이어받은 회차가 있는 작품은 원고로 세계관을 만들 수 없어요.")
            val saved = episode.versions.lastOrNull()
                ?: throw ContentFailure(422, "${episode.number}화에 저장한 원고가 없어요. 모든 회차의 원고를 저장한 뒤 다시 시작해 주세요.")
            require(saved.episode == episode.number)
            PublishedBuildEpisode(episode.number, requireNotNull(ids[episode.number]), saved.id, saved.id, saved.title, saved.body)
        }
    }

    override fun legacySettingRevision(workId: String, owner: String): Int =
        legacyWorlds.read(workId, owner).revision
}
