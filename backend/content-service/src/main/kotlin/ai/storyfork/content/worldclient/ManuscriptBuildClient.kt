package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.util.UUID

/**
 * Content 전처리가 원고 구축에 쓰는 포트다. WorldStudioClient와 분리해
 * WorkWorldService ↔ ManuscriptBuildService 생성자 순환을 막는다.
 * 회차·발행 원고 고정(freeze)은 Content가 읽고 [sources]로만 넘긴다.
 */
interface ManuscriptBuildClient {
    fun matches(id: String, owner: UUID, request: ManuscriptBuildRequest): Boolean
    fun status(id: UUID, owner: UUID): ManuscriptBuildResponse?
    /** 원고 구축 기능이 꺼져 있으면 503. */
    fun requireEnabled()
    fun failQueued(id: UUID, owner: UUID, code: String)
    fun prepare(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput)
    fun prepareUpdate(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput)

    /** 작품·세계관 구축 상태 묶음(open·반영·실패 업데이트). */
    fun worldPrep(work: String, world: UUID): WorldPrepStatus
    /** World prep-snapshot(versions·status·done·failedEpisodes·failureCode). 없으면 null. */
    fun prepSnapshot(id: String, work: String, owner: String): PrepSnapshot?
    fun frozenVersions(id: String, work: String, owner: String): List<ManuscriptBuildVersion>
    fun hasExpiredLease(id: String, work: String, owner: String): Boolean
    fun requeueSnapshot(id: String): Boolean
    fun requestKeyExists(work: String, key: String): Boolean
    fun prepJobIds(statuses: Collection<String>?, page: Int, size: Int): PrepJobPage
    fun requiresLoadReview(workWorldStudioId: UUID?, failed: List<FailedPrepJob>): Boolean
}

data class WorldPrepStatus(
    val open: Boolean,
    val reflectedVersions: Set<ManuscriptBuildVersion>,
    val failedUpdateVersions: Set<ManuscriptBuildVersion>,
)

data class PrepJobPage(val ids: List<String>, val total: Long)

/** World `prep-snapshot` 응답(#71). status는 World 원값(만료 보정 없음). */
data class PrepSnapshot(
    val versions: List<ManuscriptBuildVersion>,
    val status: String,
    val expiredLease: Boolean,
    val done: Int = 0,
    val failedEpisodes: List<Int> = emptyList(),
    val failureCode: String? = null,
)

data class FailedPrepJob(
    val id: String,
    val worldId: UUID?,
    val failedReason: String?,
    val done: Int,
    val total: Int,
    val failedEpisodes: List<Int>,
)
