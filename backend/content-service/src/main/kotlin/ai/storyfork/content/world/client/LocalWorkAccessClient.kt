package ai.storyfork.content.world.client

import ai.storyfork.content.episode.service.EpisodeService
import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.PublicationService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.repository.GenreRepository
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import java.util.UUID
import org.springframework.stereotype.Component

@Component
class LocalWorkAccessClient(
    private val access: WorkAccessService,
    private val works: WorkRepository,
    private val publication: PublicationService,
    private val episodes: EpisodeService,
    private val genres: GenreRepository,
) : WorkAccessClient {
    override fun get(id: String): WorkAccessResult = access.get(id)
    override fun own(id: String, owner: String): WorkAccessResult = access.own(id, owner)
    override fun worldStudioId(workId: String): UUID? = works.findById(workId).orElse(null)?.worldStudioId
    override fun recordSampleWorldLink(workId: String, worldId: UUID) {
        val row = works.findById(workId).orElseThrow()
        row.worldStudioId = worldId
        works.saveAndFlush(row)
    }
    override fun linkedWorkIds(worldIds: Collection<UUID>): Map<UUID, String> =
        if (worldIds.isEmpty()) emptyMap()
        else works.findAllByWorldStudioIdIn(worldIds).mapNotNull { work -> work.worldStudioId?.let { it to work.id } }.toMap()
    override fun lastPublishedOfPublicWorks(ids: Collection<String>): Map<String, Int> =
        if (ids.isEmpty()) emptyMap()
        else works.lastPublishedOfPublicWorks(ids).associate { it[0] as String to (it[1] as Number).toInt() }
    override fun publishedEpisodes(id: String): PublishedEpisodeListResponse =
        publication.publishedEpisodes(id)
    override fun list(id: String, owner: String, summary: Boolean): EpisodeListResponse =
        episodes.list(id, owner, summary)
    override fun existsByCodeAndActiveTrue(code: String): Boolean =
        genres.existsByCodeAndActiveTrue(code)
}
