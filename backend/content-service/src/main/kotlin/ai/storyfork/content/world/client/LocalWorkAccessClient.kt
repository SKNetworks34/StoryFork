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
import java.util.UUID
import org.springframework.stereotype.Component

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
) : WorkAccessClient {
    override fun get(id: String): WorkAccessResult = access.get(id)
    override fun own(id: String, owner: String): WorkAccessResult = access.own(id, owner)
    override fun worldStudioId(workId: String): UUID? = works.findById(workId).orElse(null)?.worldStudioId
    override fun recordSampleWorldLink(workId: String, worldId: UUID) {
        val row = works.findById(workId).orElseThrow()
        row.worldStudioId = worldId
        works.saveAndFlush(row)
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
}
