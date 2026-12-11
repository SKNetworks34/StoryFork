package ai.storyfork.world.client

import ai.storyfork.world.client.dto.EpisodeListResponse
import ai.storyfork.world.client.dto.ManuscriptBuildContinueUpdateRequest
import ai.storyfork.world.client.dto.PublishedBuildEpisode
import ai.storyfork.world.client.dto.PublishedEpisodeListResponse
import ai.storyfork.world.client.dto.SampleWorldReservation
import ai.storyfork.world.client.dto.WorkAccessResult
import java.util.UUID

/** World → Content 작품 접근·공개 기준 회차·원고 발췌·활성 장르. */
interface WorkAccessClient {
    fun get(id: String): WorkAccessResult
    fun own(id: String, owner: String): WorkAccessResult
    fun worldStudioId(workId: String): UUID?
    fun recordSampleWorldLink(workId: String, worldId: UUID)
    fun sampleWorldReservations(): List<SampleWorldReservation>
    fun lastPublishedOfPublicWorks(ids: Collection<String>): Map<String, Int>
    fun publishedEpisodes(id: String): PublishedEpisodeListResponse
    fun list(id: String, owner: String, summary: Boolean = false): EpisodeListResponse
    fun existsByCodeAndActiveTrue(code: String): Boolean
    fun episodeIds(workId: String): Map<Int, String>
    fun publishedBuildEpisodes(workId: String): List<PublishedBuildEpisode>
    fun replacementContentVersions(workId: String, selected: Map<Int, String>): Map<Int, String>
    fun worksWithCover(workIds: Collection<String>): Set<String>
    fun manuscriptBuildSources(workId: String, owner: String): List<PublishedBuildEpisode>
    fun legacySettingRevision(workId: String, owner: String): Int
    fun continueManuscriptBuildUpdate(request: ManuscriptBuildContinueUpdateRequest)
}
