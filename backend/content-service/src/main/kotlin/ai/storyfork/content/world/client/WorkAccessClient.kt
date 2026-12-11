package ai.storyfork.content.world.client

import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.service.dto.WorkAccessResult
import java.util.Optional
import java.util.UUID

/**
 * World → Content 작품 접근·공개 기준 회차·원고 발췌·활성 장르.
 * 기본 구현은 현 WorkAccess·WorkRepository·Publication·Episode·Genre 위임.
 */
interface WorkAccessClient {
    fun get(id: String): WorkAccessResult
    fun own(id: String, owner: String): WorkAccessResult
    fun findById(id: String): Optional<WorkEntity>
    fun saveAndFlush(entity: WorkEntity): WorkEntity
    fun findAllByWorldStudioIdIn(worldStudioIds: Collection<UUID>): List<WorkEntity>
    fun lastPublishedOfPublicWorks(ids: Collection<String>): List<Array<Any>>
    fun publishedEpisodes(id: String): PublishedEpisodeListResponse
    fun list(id: String, owner: String, summary: Boolean = false): EpisodeListResponse
    fun existsByCodeAndActiveTrue(code: String): Boolean
}
