package ai.storyfork.content.world.client

import ai.storyfork.content.episode.service.dto.EpisodeListResponse
import ai.storyfork.content.publication.service.dto.PublishedEpisodeListResponse
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.world.client.dto.PublishedBuildEpisode
import ai.storyfork.content.world.client.dto.SampleWorldReservation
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
    /** V16이 예약한 샘플 세계관(작품·세계관 id 짝). worldstudio 행은 World 시더가 만든다. */
    fun sampleWorldReservations(): List<SampleWorldReservation>
    fun lastPublishedOfPublicWorks(ids: Collection<String>): Map<String, Int>
    fun publishedEpisodes(id: String): PublishedEpisodeListResponse
    fun list(id: String, owner: String, summary: Boolean = false): EpisodeListResponse
    fun existsByCodeAndActiveTrue(code: String): Boolean
    /** 회차 번호 → 회차 id(원고 구축 스냅샷의 episodeId). */
    fun episodeIds(workId: String): Map<Int, String>
    /** 발행본 회차 본문·버전(원고 구축 업데이트 입력). */
    fun publishedBuildEpisodes(workId: String): List<PublishedBuildEpisode>
    /**
     * [selected](회차 번호 → contentVersionId) 중 교체·재발행으로 고른 발행본만 남긴다.
     * ManuscriptBuildSnapshot.replacements와 같은 판정이다.
     */
    fun replacementContentVersions(workId: String, selected: Map<Int, String>): Map<Int, String>
    /** [workIds] 중 표지(회차 0 content_image)가 있는 작품 id. */
    fun worksWithCover(workIds: Collection<String>): Set<String>
    /**
     * 원고 구축 스냅샷용 저장본을 한 트랜잭션에서 고정한다(list+episodeIds).
     * World가 HTTP를 두 번 치지 않도록 한다.
     */
    fun manuscriptBuildSources(workId: String, owner: String): List<PublishedBuildEpisode>
    /** 옛 설정집(WorldService) revision. 샘플 연결 전용. */
    fun legacySettingRevision(workId: String, owner: String): Int
}
