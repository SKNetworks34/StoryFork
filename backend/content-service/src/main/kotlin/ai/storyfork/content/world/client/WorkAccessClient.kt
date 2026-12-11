package ai.storyfork.content.world.client

import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.service.dto.WorkAccessResult
import java.util.UUID

/**
 * World → Content 작품 접근·공개 기준 회차·원고 발췌·활성 장르.
 * 기본 구현은 현 WorkAccess·WorkRepository·Publication·Episode·Genre 위임.
 */
interface WorkAccessClient {
    fun get(id: String): WorkAccessResult
    fun own(id: String, owner: String): WorkAccessResult
    fun worldStudioId(workId: String): UUID?
    /** 샘플 시더가 확인한 세계관을 작품에 연결한다(world_studio_id 기록). */
    fun recordSampleWorldLink(workId: String, worldId: UUID)
    fun linkedWorkIds(worldIds: Collection<UUID>): Map<UUID, String>
    fun lastPublishedOfPublicWorks(ids: Collection<String>): Map<String, Int>
    fun publishedEpisodes(id: String): PublishedEpisodeListResponse
    fun list(id: String, owner: String, summary: Boolean = false): EpisodeListResponse
    fun existsByCodeAndActiveTrue(code: String): Boolean
}
