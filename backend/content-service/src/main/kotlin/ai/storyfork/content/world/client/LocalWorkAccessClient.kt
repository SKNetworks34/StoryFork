package ai.storyfork.content.world.client

import ai.storyfork.content.episode.service.EpisodeService
import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.PublicationService
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.repository.GenreRepository
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import java.util.Optional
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
    override fun findById(id: String): Optional<WorkEntity> = works.findById(id)
    override fun saveAndFlush(entity: WorkEntity): WorkEntity = works.saveAndFlush(entity)
    override fun findAllByWorldStudioIdIn(worldStudioIds: Collection<UUID>): List<WorkEntity> =
        works.findAllByWorldStudioIdIn(worldStudioIds)
    override fun lastPublishedOfPublicWorks(ids: Collection<String>): List<Array<Any>> =
        works.lastPublishedOfPublicWorks(ids)
    override fun publishedEpisodes(id: String): PublishedEpisodeListResponse =
        publication.publishedEpisodes(id)
    override fun list(id: String, owner: String, summary: Boolean): EpisodeListResponse =
        episodes.list(id, owner, summary)
    override fun existsByCodeAndActiveTrue(code: String): Boolean =
        genres.existsByCodeAndActiveTrue(code)
}
