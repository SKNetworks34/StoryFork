package ai.storyfork.content.preprocessing.entity

import ai.storyfork.content._common.exception.checkContent
import ai.storyfork.content.preprocessing.domain.PREPROCESSING_STAGES
import ai.storyfork.content.preprocessing.domain.PreprocessingKind
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus
import ai.storyfork.content.preprocessing.domain.checkProgress
import jakarta.persistence.*
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** 회차 원고 전처리 작업 한 건(DEC-50, #343). 실행은 AI 서비스가 하고 이 행은 접수·진행·실패만 기록한다. */
@Entity
@Table(name = "preprocessing_job")
class PreprocessingJobEntity(
    @field:Id @field:Column(name = "id")
    var id: String = "",
    @field:Column(name = "work_id")
    var workId: String = "",
    /** 접수 때 작품에 연결돼 있던 WorldStudio 세계관이다. 연결이 없으면 null이다. */
    @field:Column(name = "world_id")
    var worldId: UUID? = null,
    @field:Column(name = "member_id")
    var memberId: String = "",
    @field:Column(name = "status")
    var status: String = PreprocessingStatus.QUEUED,
    @field:Column(name = "done")
    var done: Int = 0,
    @field:Column(name = "total")
    var total: Int = 0,
    @field:Column(name = "failed_episodes", columnDefinition = "integer[]")
    @field:JdbcTypeCode(SqlTypes.ARRAY)
    var failedEpisodes: List<Int> = emptyList(),
    @field:Column(name = "failed_reason")
    var failedReason: String? = null,
    @field:Column(name = "created_at")
    var createdAt: Instant = Instant.now().truncatedTo(ChronoUnit.MICROS),
    @field:Column(name = "started_at")
    var startedAt: Instant? = null,
    @field:Column(name = "finished_at")
    var finishedAt: Instant? = null,
    /** initial: 빈 세계관의 최초 구축, update: 발행 회차를 세계관 초안에 더하는 작업(2026-11-22). 접수 때 정한다. */
    @field:Column(name = "kind")
    var kind: String = PreprocessingKind.INITIAL,
    /** 회원 시작 최초 구축의 Core 예약 operationKey. 재시도마다 새로 쓴다(#52). */
    @field:Column(name = "credit_key")
    var creditKey: String? = null,
) {
    /**
     * AI가 보고한 단계·진행을 기록한다. 종료한 작업은 409, 값 오류는 422다. [failed]가 있으면 그 고정 사유로 작업을 끝낸다.
     * 시작 시각은 처음 진행 중이 될 때 한 번만 남긴다.
     */
    fun report(stage: String, done: Int, total: Int, failedEpisodes: List<Int>, failed: String?, now: Instant) {
        checkContent(status in PreprocessingStatus.OPEN, 409, "이미 끝난 전처리 작업이에요.")
        checkProgress(stage, done, total, failedEpisodes, failed)
        this.done = done
        this.total = total
        this.failedEpisodes = failedEpisodes.sorted()
        if (failed != null) return fail(failed, now)
        status = PREPROCESSING_STAGES.getValue(stage)
        if (startedAt == null) startedAt = now
    }

    fun fail(reason: String, now: Instant) {
        status = PreprocessingStatus.FAILED
        failedReason = reason
        finishedAt = now
    }

    /**
     * World prep-snapshot으로 OPEN 행만 갱신한다(#71 pull-refresh). `unknown`은 `loading`으로 저장하고,
     * `started_at`은 queued가 아니면 비어 있을 때만, `finished_at`은 completed·failed가 될 때 관측 시각을 쓴다.
     */
    fun applyWorldSnapshot(status: String, done: Int, failedEpisodes: List<Int>, failureCode: String?, now: Instant) {
        if (this.status !in PreprocessingStatus.OPEN) return
        val mapped = if (status == "unknown") PreprocessingStatus.LOADING else status
        this.status = mapped
        this.done = done
        this.failedEpisodes = if (status == "failed") failedEpisodes.sorted() else emptyList()
        this.failedReason = failureCode
        if (mapped != PreprocessingStatus.QUEUED && startedAt == null) startedAt = now
        if (mapped == PreprocessingStatus.COMPLETED || mapped == PreprocessingStatus.FAILED) finishedAt = now
    }

    /**
     * 실패한 작업만 다시 접수하려고 대기로 되돌린다(그 밖은 409). 끝 상태는 지우고 진행 수·실패 회차는 AI의 다음 보고가 바꿀 때까지 둔다.
     * World requeue 성공 뒤 Content가 자기 트랜잭션에서 queued로 쓴다(#71, 트리거 미러 없음).
     */
    fun requeue() {
        checkContent(status == PreprocessingStatus.FAILED, 409, "실패한 작업만 다시 실행할 수 있어요.")
        status = PreprocessingStatus.QUEUED
        failedReason = null
        startedAt = null
        finishedAt = null
    }
}
