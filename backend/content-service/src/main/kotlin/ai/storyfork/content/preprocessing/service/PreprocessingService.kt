package ai.storyfork.content.preprocessing.service

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content._common.exception.checkContent
import ai.storyfork.content.auth.config.operatorReading
import ai.storyfork.content.auth.service.CoreCreditService
import ai.storyfork.content.auth.service.releaseQuietly
import ai.storyfork.content.auth.service.settleQuietly
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.preprocessing.client.PreprocessingAiClient
import ai.storyfork.content.preprocessing.client.PreprocessingAiFailure
import ai.storyfork.content.preprocessing.client.dto.PreprocessingAiRequest
import ai.storyfork.content.preprocessing.domain.PreprocessingKind
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus
import ai.storyfork.content.preprocessing.entity.PreprocessingJobEntity
import ai.storyfork.content.preprocessing.repository.PreprocessingJobRepository
import ai.storyfork.content.preprocessing.service.dto.PreprocessingJobListResponse
import ai.storyfork.content.preprocessing.service.dto.PreprocessingJobResponse
import ai.storyfork.content.preprocessing.service.dto.PreprocessingProgressRequest
import ai.storyfork.content.preprocessing.service.dto.PreprocessingUpdateResponse
import ai.storyfork.content.work.domain.workPage
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.preprocessing.ManuscriptBuildFinished
import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildSnapshot
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.worldclient.FailedPrepJob
import ai.storyfork.content.worldclient.ManuscriptBuildClient
import ai.storyfork.content.worldclient.PrepSnapshot
import ai.storyfork.content.world.service.blocks
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * 회차 원고 전처리 작업의 접수·진행·재실행(DEC-50, #343 틀 단계)이다. 추출·정리·적재는 AI 서비스가 하고 여기는 작업 기록만 소유한다.
 * AI 호출 동안 DB 트랜잭션·행 잠금을 열어 두지 않도록 클래스에 트랜잭션을 걸지 않고 DB 쓰기마다 [transaction]으로 묶는다.
 * 회차·발행 원고 고정은 Content([snapshot])가 읽고 World 포트에는 결과만 넘긴다.
 */
@Service
class PreprocessingService(
    private val works: WorkRepository,
    private val episodes: EpisodeRepository,
    private val jobs: PreprocessingJobRepository,
    private val ai: PreprocessingAiClient,
    private val build: ManuscriptBuildClient,
    private val snapshot: ManuscriptBuildSnapshot,
    private val worlds: WorkWorldService,
    private val credits: CoreCreditService,
    @Qualifier("contentTransactions") private val transaction: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 소유자가 작품의 저장 회차 전체로 전처리를 접수한다. 소유자가 아니거나 없는 작품은 404, 저장 회차가 없으면 422,
     * 가장 최근 작업이 진행 중이거나 완료면 409다. 작업을 queued로 저장하고 최초 입력을 준비한 뒤에 AI에 접수한다. 입력을 준비할 수 없으면 404·409·422이고 접수 행을 지운다. AI의 접수 응답이 없으면 작업을 queued로 둔 채 502다(받았는지 알 수 없어 실패로 덮지 않는다).
     */
    /**
     * [chargeCredits]가 true면(회원 POST) 접수 때 상한을 예약하고 progress의 credits/failed로 정산·해제한다.
     * 발행 자동 접수([startInitialOnPublish])는 false라 예약하지 않는다(#9).
     */
    fun start(workId: String, owner: String, request: ManuscriptBuildRequest? = null, chargeCredits: Boolean = true): PreprocessingJobResponse {
        val work = ownedWork(workId, owner)
        if (request != null) checkContent(request.consent && request.key.matches(Regex("[A-Za-z0-9:_-]{1,200}")), 422, "작가 동의와 요청 키가 필요해요.")
        val actor = UUID.fromString(owner)
        val last = jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(workId, PreprocessingKind.INITIAL)?.let { refreshOpen(it) }
        if (last != null) guardQueuedSnapshot(last, frozenNumbers(last.id, workId, owner))
        if (last != null && request != null && build.matches(last.id, actor, request)) {
            val current = build.status(UUID.fromString(last.id), actor) ?: throw missing()
            if (request.resumeToken != null) {
                checkContent(request.resumeToken == current.executionToken, 409, "재개할 작업이 변경되었어요.")
                return retry(last.id, ownerDetail = true)
            }
            if (current.status == "queued" || current.status == "unknown" && last.status == PreprocessingStatus.LOADING) {
                val hold = memberHold(request.key, owner, last, renew = false)
                return handOff(last, frozenNumbers(last.id, workId, owner),
                    creditLimit = hold?.first, creditReservationId = hold?.second)
            }
            return ownerView(last)
        }
        checkContent(request?.resumeToken == null, 409, "기존 요청으로만 재개할 수 있어요.")
        val id = UUID.randomUUID()
        val world = work.worldStudioId ?: request?.worldId ?: id
        checkContent(request == null || request.worldId == world, 409, "작품에 연결된 세계관이 달라요.")
        // World·원고 고정은 claim(트랜잭션) 밖 — Content 잠금 안에서 World HTTP를 부르지 않는다(#52).
        if (request != null && build.requestKeyExists(workId, request.key))
            throw ContentFailure(409, "이 요청 키는 이미 이전 작업에 사용됐어요.", "PREPROCESSING_REQUEST_KEY_USED")
        if (last != null && requiresLoadReview(workId))
            throw ContentFailure(409, "이전 작업의 적재 여부를 먼저 확인해 주세요.", "PREPROCESSING_LOAD_REVIEW_REQUIRED")
        checkContent(episodes.savedNumbers(workId).isNotEmpty(), 422, "저장한 회차가 있어야 세계관을 만들 수 있어요.")
        val frozen = freeze(workId, owner)
        val creditKey = if (chargeCredits) newCreditKey(id.toString()) else null
        val (job, input) = claim {
            val previous = jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(workId, PreprocessingKind.INITIAL)
            checkContent(previous == null || previous.status == PreprocessingStatus.FAILED, 409, OPEN_JOB_EXISTS)
            jobs.saveAndFlush(PreprocessingJobEntity(id=id.toString(), workId=workId, worldId=world,
                memberId=owner, total=frozen.episodes.size, creditKey=creditKey)) to frozen
        }
        val reservation = if (creditKey != null) {
            try {
                credits.reserve(owner, creditKey, WORLD_PREPROCESSING_CREDIT_LIMIT)
            } catch (error: Exception) {
                if ((error as? ContentFailure)?.code != "INSUFFICIENT_CREDIT") releaseQuietly(credits, owner, creditKey)
                discard(job, workId, owner)
                throw error
            }
        } else null
        try {
            build.prepare(id, workId, actor, request ?: ManuscriptBuildRequest(world, id.toString(), true), input)
        } catch (error: Exception) {
            if (reservation != null) releaseQuietly(credits, owner, creditKey!!)
            discard(job, workId, owner)
            throw error
        }
        // AI 접수 502는 worker가 이미 실행권을 얻었을 수 있어 예약을 해제하지 않는다(진행 보고·정리 작업이 닫는다).
        return handOff(job, input.episodes.map { it.number },
            creditLimit = if (reservation != null) WORLD_PREPROCESSING_CREDIT_LIMIT else null,
            creditReservationId = reservation)
    }

    fun completedInitialBuild(workId: String, world: UUID): Boolean =
        jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(workId, PreprocessingKind.INITIAL)
            ?.let { refreshOpen(it) }
            ?.let { it.status == PreprocessingStatus.COMPLETED && it.worldId == world } == true

    /**
     * 첫 발행 커밋 콜백에서 아직 묶여 있는 발행 트랜잭션을 중단하고 접수한다. 연결된 세계관의 최초 구축이 끝났으면 발행 회차 업데이트이고,
     * 아니면 원고 가져오기와 같은 [start]로 최초 구축을 접수한다(DEC-53 보완, 2026-11-25): 세계관이 없는 소설은 새 비공개 세계관에(자기 세계관 없이 원작 세계관을 이어받는 Fork 제외),
     * 세계관은 연결됐는데 마지막 최초 구축이 실패했거나 없으면(원고 가져오기로 시작했다 실패한 것도 같다) 그 세계관에 다시 접수한다. 진행 중·완료·적재 확인 필요면 접수하지 않는다.
     * 어느 쪽이든 예외 없이 결과 코드만 돌려준다. 이어서 접수하는 [continueUpdate]는 최초 구축을 건드리지 않는다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED, transactionManager = "contentTransactionManager")
    fun startUpdate(workId: String, owner: String, versionId: String, allowInitial: Boolean = true): String {
        val key = "publish:$versionId"
        val result = enqueueUpdate(workId, owner, key)
        return if (allowInitial && (result == NO_WORLD || result == INITIAL_NOT_COMPLETED))
            startInitialOnPublish(workId, owner, key, result) else result
    }

    /**
     * [initialWorld]가 고른 세계관으로 최초 구축을 접수한다. 고른 세계관이 없으면 업데이트 접수의 사유 [result]를 그대로 돌려주고, 거절·실패(이미 진행 중이거나 끝난 최초 구축은 [start]가 409로 거절해
     * 두 번째 세계관을 만들지 않는다)도 던지지 않고 결과 코드만 돌려준다(발행은 이미 끝났다).
     */
    private fun startInitialOnPublish(workId: String, owner: String, key: String, result: String): String = try {
        initialWorld(workId, owner, result)?.let { start(workId, owner, ManuscriptBuildRequest(it, key, true), chargeCredits = false); "INITIAL_STARTED" } ?: result
    } catch (e: ContentFailure) {
        e.code ?: "HTTP_${e.status}"
    } catch (e: RuntimeException) {
        e.javaClass.simpleName
    }

    /**
     * 이 발행이 최초 구축을 접수할 세계관이다(없으면 접수하지 않는다). [NO_WORLD](연결된 세계관 없음)면 새 세계관이고 이어받는 Fork는 null,
     * [INITIAL_NOT_COMPLETED](연결은 있는데 최초 구축이 안 끝남)면 마지막 최초 구축 작업이 실패했거나 없을 때만 연결된 그 세계관이다
     * (진행 중·queued·로딩·다른 세계관의 완료는 null, 적재 확인이 필요하면 [start]가 거절한다).
     */
    private fun initialWorld(workId: String, owner: String, result: String): UUID? {
        if (result == NO_WORLD) return UUID.randomUUID().takeUnless { worlds.inheritsWorld(workId, owner) }
        val last = jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(workId, PreprocessingKind.INITIAL)
        return if (last == null || last.status == PreprocessingStatus.FAILED) works.findById(workId).orElse(null)?.worldStudioId else null
    }

    /** World 구축 update 완료·실패 커밋 뒤 World→Content 포트로 접수한다. */
    fun continueUpdate(event: ManuscriptBuildFinished) {
        val result = enqueueUpdate(event.workId, event.owner.toString(), "continue:${event.jobId}:${event.jobVersion}", event.worldId)
        log.info("세계관 후속 업데이트 접수: work={} result={}", event.workId, result)
    }

    /** 두 자동 진입점이 같은 잠금 안에서 진행 작업과 이미 처리한 회차를 읽고, 접수 자리를 하나만 확보한다. */
    private fun enqueueUpdate(workId: String, owner: String, key: String, expectedWorld: UUID? = null): String {
        return try {
            // World·원고 고정은 claim 밖. claim 안에서는 Content 행만 다시 확인한다(#52).
            val peek = works.findById(workId).orElse(null)?.takeIf { it.ownerId == owner && it.deletedAt == null }
                ?: throw ContentFailure(404, "작품을 찾을 수 없어요.", "NO_WORK")
            val world = peek.worldStudioId?.takeIf { expectedWorld == null || it == expectedWorld }
                ?: throw ContentFailure(409, "연결된 세계관을 확인해 주세요.", NO_WORLD)
            refreshOpenJobs(workId)
            if (!completedInitialBuild(workId, world))
                throw ContentFailure(409, "세계관의 최초 구축이 끝나야 해요.", INITIAL_NOT_COMPLETED)
            val prep = worldPrep(workId, world)
            if (prep.open) throw ContentFailure(409, OPEN_JOB_EXISTS, "OPEN_JOB")
            val excluded = prep.reflectedVersions + prep.failedUpdateVersions
            val frozen = freezeUpdate(workId, excluded)
                ?: throw ContentFailure(409, "새로 반영할 회차가 없어요.", "NO_NEW_EPISODES")
            val keyUsed = build.requestKeyExists(workId, key)
            val (job, input) = claim {
                val work = works.lockAll(listOf(workId)).singleOrNull()?.takeIf { it.ownerId == owner && it.deletedAt == null }
                    ?: throw ContentFailure(404, "작품을 찾을 수 없어요.", "NO_WORK")
                checkContent(work.worldStudioId == world, 409, "연결된 세계관을 확인해 주세요.")
                if (keyUsed)
                    throw ContentFailure(409, "이 요청 키는 이미 이전 작업에 사용됐어요.", "PREPROCESSING_REQUEST_KEY_USED")
                reserveUpdate(workId, owner, world, frozen) to frozen
            }
            prepareAndHandOffUpdate(job, key, input, ownerDetail = false)
            "STARTED"
        } catch (e: ContentFailure) {
            e.code ?: "HTTP_${e.status}"
        } catch (e: RuntimeException) {
            e.javaClass.simpleName
        }
    }

    private fun reserveUpdate(workId: String, owner: String, world: UUID, input: ManuscriptBuildInput): PreprocessingJobEntity =
        jobs.saveAndFlush(PreprocessingJobEntity(id = UUID.randomUUID().toString(), workId = workId, worldId = world,
            memberId = owner, total = input.episodes.size, kind = PreprocessingKind.UPDATE))

    /** 기존 작업을 재개하지 않는 새 update는 고정 입력을 먼저 저장한 뒤 AI에 넘긴다. */
    private fun prepareAndHandOffUpdate(
        job: PreprocessingJobEntity, key: String, input: ManuscriptBuildInput, ownerDetail: Boolean,
    ): PreprocessingJobResponse {
        try {
            build.prepareUpdate(UUID.fromString(job.id), job.workId, UUID.fromString(job.memberId),
                ManuscriptBuildRequest(requireNotNull(job.worldId), key, true), input)
        } catch (error: Exception) {
            discard(job, job.workId, job.memberId)
            throw error
        }
        return handOff(job, input.episodes.map { it.number }, ownerDetail)
    }

    /**
     * 접수가 성립하지 않았다. 최초 입력이 만들어지지 않았으면 접수 행을 지우고(실패 행으로 남기면 작품이 적재 확인 대기로 영구히 막힌다) 만들어진 뒤의 실패만 failed 행으로 남긴다.
     * World 스냅샷 조회는 Content 잠금 밖 — 잠금 중 World HTTP가 같은 preprocessing_job을 갱신하면 교착한다.
     * 조회 자체가 실패하면 입력이 없다고 보고 행을 지워 start/retry가 guardQueuedSnapshot에 막히지 않게 한다.
     */
    private fun discard(job: PreprocessingJobEntity, workId: String, owner: String) {
        val hasFrozen = runCatching { frozenNumbers(job.id, workId, owner).isNotEmpty() }.getOrDefault(false)
        transaction.executeWithoutResult {
            val row = jobs.lock(job.id) ?: return@executeWithoutResult
            if (!hasFrozen) jobs.delete(row)
            else {
                row.fail("최초 입력 준비 결과를 확인해 주세요.", Instant.now())
                jobs.saveAndFlush(row)
            }
        }
    }

    /**
     * 소유자 화면용 최신 작업이다. 소유자가 아니거나 없는 작품은 404, 아직 접수한 적이 없으면 404 PREPROCESSING_NOT_STARTED다.
     * 기존 필드는 최초 구축 작업이고 `update`는 진행 중인 업데이트를 우선하며 없으면 가장 최근 것을 싣는다.
     */
    fun latest(workId: String, owner: String): PreprocessingJobResponse {
        ownedWork(workId, owner)
        val job = refreshOpen(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(workId, PreprocessingKind.INITIAL)
            ?: throw ContentFailure(404, "전처리 작업이 없어요.", "PREPROCESSING_NOT_STARTED"))
        val update = (jobs.findFirstByWorkIdAndKindAndStatusInOrderByCreatedAtDesc(workId, PreprocessingKind.UPDATE, PreprocessingStatus.OPEN)
            ?: jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(workId, PreprocessingKind.UPDATE))
            ?.let { refreshOpen(it) }?.let(::updateView)
        return ownerView(job, inspectQueued = true).copy(update = update)
    }

    /** AI의 진행 보고를 기록한다. 없는 작업은 404, 이미 끝난 작업은 409, 값 오류는 422다. 회원 시작 최초 구축은 failed면 해제·credits면 정산한다(#9). */
    fun progress(jobId: String, request: PreprocessingProgressRequest): PreprocessingJobResponse {
        // World 스냅샷 조회는 트랜잭션 밖(#52).
        val peek = jobs.findById(jobId).orElse(null) ?: throw missing()
        val frozen = frozenNumbers(peek.id, peek.workId, peek.memberId).isNotEmpty()
        val (response, member, key) = requireNotNull(transaction.execute {
            val job = jobs.lock(jobId) ?: throw missing()
            if (frozen) {
                // 원고 고정 입력 경로는 manuscript-build가 상태를 바꾼다. credits/failed만 받아 정산·해제한다(#9).
                checkContent(request.credits != null || request.failed != null, 409, "저장된 실행 결과로만 진행 상태를 변경할 수 있어요.")
                Triple(view(job), job.memberId, job.creditKey ?: legacyCreditKey(jobId))
            } else {
                job.report(request.stage, request.done, request.total, request.failedEpisodes, request.failed, Instant.now())
                Triple(view(jobs.saveAndFlush(job)), job.memberId, job.creditKey ?: legacyCreditKey(jobId))
            }
        })
        when {
            request.failed != null -> releaseQuietly(credits, member, key)
            request.credits != null -> settleQuietly(credits, member, key, request.credits.min(WORLD_PREPROCESSING_CREDIT_LIMIT))
        }
        return response
    }

    /**
     * 운영 감시용 목록이다. World 작업 행(manuscript_build_job)이 있는 작업만 최신 접수 순으로 보인다. [status]는 소문자 상태 이름, [page]는 0부터, [size]는 1~100(기본 20)이며 틀린 값은 422다.
     * 작업 행의 `unknown`(적재 결과 확인 대기)은 운영 화면이 모르는 상태라 `loading`으로 보이고, `loading` 필터는 둘 다 찾는다.
     */
    fun list(status: String?, page: String?, size: String?): PreprocessingJobListResponse {
        checkContent(status == null || status in PreprocessingStatus.ALL, 422, "status 값을 확인해 주세요.")
        // page를 채워 부르면 workPage는 항상 값을 준다(기본 size는 그쪽 기본값).
        val window = requireNotNull(workPage(page ?: "0", size))
        val statuses = if (status == null) null
            else if (status == PreprocessingStatus.LOADING) listOf(status, UNCONFIRMED) else listOf(status)
        val page = build.prepJobIds(statuses, window.page, window.size)
        val byId = jobs.findAllById(page.ids).associateBy { it.id }
        // ponytail: OPEN 행만 한 건씩 prep-snapshot(#71). 느리면 prep-jobs에 행 데이터 추가가 승급 경로.
        val rows = page.ids.mapNotNull { byId[it] }.map(::refreshOpen)
        return PreprocessingJobListResponse(rows.map(::view), page.total)
    }

    /**
     * 운영 재실행이다. 최초 구축은 가장 최근 작업을, 업데이트는 다른 작업이 진행 중이지 않으면 이전 실패 작업도 다시 접수한다.
     * 고정 입력과 저장한 추출 결과를 재사용한다. SOURCE_CHANGED는 현재 발행본으로 새 작업을 만든다.
     */
    fun retry(jobId: String, ownerDetail: Boolean = false): PreprocessingJobResponse {
        // World 읽기·requeue는 Content 트랜잭션 밖. claim 안에서는 Content 행만 다시 확인한다(#52).
        val peek = jobs.findById(jobId).orElse(null) ?: throw missing()
        refreshOpenJobs(peek.workId)
        val existing = refreshOpen(jobs.findById(jobId).orElse(null) ?: throw missing())
        val versions = build.frozenVersions(existing.id, existing.workId, existing.memberId)
        guardQueuedSnapshot(existing, versions.map { it.number })
        val expired = existing.status == PreprocessingStatus.RUNNING &&
            build.hasExpiredLease(existing.id, existing.workId, existing.memberId)
        checkContent(existing.status == PreprocessingStatus.FAILED || expired, 409, "실패하거나 실행권이 만료된 작업만 다시 실행할 수 있어요.")
        val prep = existing.worldId?.let { worldPrep(existing.workId, it) }
        val sourceChanged = existing.kind == PreprocessingKind.UPDATE && existing.failedReason == "SOURCE_CHANGED"
        val sourceChangedInput = if (sourceChanged) {
            if (versions.isEmpty()) throw missingSnapshot()
            freezeUpdate(existing.workId, prep?.reflectedVersions ?: emptySet(), only = versions.map { it.number }.toSet())
                ?: throw ContentFailure(409, "다시 반영할 수 있는 발행 회차가 없어요.")
        } else null
        val (job, numbers, replacement) = claim {
            val job = jobs.lock(jobId) ?: throw missing()
            guardQueuedSnapshot(job, versions.map { it.number })
            checkContent(job.status == PreprocessingStatus.FAILED ||
                (expired && job.status == PreprocessingStatus.RUNNING), 409, "실패하거나 실행권이 만료된 작업만 다시 실행할 수 있어요.")
            if (job.kind == PreprocessingKind.UPDATE) {
                val work = works.lockAll(listOf(job.workId)).singleOrNull()
                val world = job.worldId
                checkContent(world != null && work != null && work.worldStudioId == world && work.ownerId == job.memberId && work.deletedAt == null,
                    409, "작품에 연결된 세계관이 달라요.")
                checkContent(expired || prep?.open != true, 409, "같은 세계관에 진행 중인 전처리 작업이 있어요.")
            } else {
                checkContent(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(job.workId, job.kind)?.id == job.id,
                    409, "더 새로운 전처리 작업이 있어 다시 실행할 수 없어요.")
            }
            if (sourceChangedInput != null) {
                val replacement = reserveUpdate(job.workId, job.memberId, requireNotNull(job.worldId), sourceChangedInput)
                return@claim Triple(replacement, emptyList<Int>(), sourceChangedInput)
            }
            val frozen = if (job.kind == PreprocessingKind.UPDATE) {
                if (versions.isEmpty()) throw missingSnapshot()
                val reflected = prep?.reflectedVersions ?: emptySet()
                checkContent(versions.none { it.versionId == null }, 409, "원래 발행 버전을 확인할 수 없어요.")
                checkContent(versions.none { reflected.blocks(it.number, requireNotNull(it.versionId)) },
                    409, "이미 다른 작업으로 세계관에 반영된 버전이 있어 다시 실행할 수 없어요.")
                versions.map { it.number }
            } else versions.map { it.number }
            if (frozen.isEmpty()) throw missingSnapshot()
            val numbers = job.failedEpisodes.ifEmpty { frozen }
            checkContent(frozen.containsAll(numbers), 409, "최초 입력과 실패 회차가 일치하지 않아요.")
            checkContent(numbers.isNotEmpty(), 422, "저장한 회차가 있어야 다시 실행할 수 있어요.")
            Triple(job, numbers, null)
        }
        if (replacement != null) return prepareAndHandOffUpdate(job, "retry:${job.id}", replacement, ownerDetail)
        checkContent(build.requeueSnapshot(job.id), 409, "스냅샷의 실행 상태를 확인해 주세요.")
        // World requeue 뒤 queued 전환은 Content 트랜잭션에서 직접 쓴다(#71, 트리거 없음).
        val queued = claim {
            val locked = jobs.lock(job.id) ?: throw missing()
            if (expired) locked.status = PreprocessingStatus.FAILED
            locked.requeue()
            jobs.saveAndFlush(locked)
        }
        val hold = if (queued.kind == PreprocessingKind.INITIAL) {
            // 상태 조회 실패는 무료 실행 대신 명시적 실패(#52).
            val detail = build.status(UUID.fromString(queued.id), UUID.fromString(queued.memberId))
                ?: throw ContentFailure(502, "작업 상태를 확인할 수 없어요.", "PREPROCESSING_STATUS_UNAVAILABLE")
            memberHold(detail.requestKey, queued.memberId, queued, renew = true)
        } else null
        return handOff(queued, numbers, ownerDetail, creditLimit = hold?.first, creditReservationId = hold?.second)
    }

    /** 회원 시작 최초 구축만 상한을 다시 싣는다. 발행 자동(`publish:`)·업데이트는 없음. [renew]면 이전 열린 예약을 해제하고 새 키를 쓴다(#52). */
    private fun memberHold(requestKey: String?, member: String, job: PreprocessingJobEntity, renew: Boolean): Pair<BigDecimal, String>? {
        if (requestKey == null || requestKey.startsWith("publish:")) return null
        val key = if (!renew) {
            // 구행(creditKey null)은 legacy 키를 그대로 쓰고, 새 키를 만들지 않는다.
            job.creditKey ?: legacyCreditKey(job.id)
        } else {
            // Core는 열린 같은 키를 그대로 돌려주므로 새 키 전에 이전 키를 해제한다.
            releaseQuietly(credits, member, job.creditKey ?: legacyCreditKey(job.id))
            newCreditKey(job.id).also { next ->
                // 트랜잭션 밖 엔티티 saveAndFlush는 pull-refresh가 쓴 status·done을 덮을 수 있어 lock 후 creditKey만 저장한다.
                claim {
                    val locked = jobs.lock(job.id) ?: throw missing()
                    locked.creditKey = next
                    jobs.saveAndFlush(locked)
                }
                job.creditKey = next
            }
        }
        return WORLD_PREPROCESSING_CREDIT_LIMIT to credits.reserve(member, key, WORLD_PREPROCESSING_CREDIT_LIMIT)
    }

    private fun newCreditKey(jobId: String) = "world-preprocessing:$jobId:${UUID.randomUUID()}"
    private fun legacyCreditKey(jobId: String) = "world-preprocessing:$jobId"

    /** 트랜잭션 안에서 접수·재실행 상태를 바꾼다. 같은 작품의 진행 중·완료 작업이 이미 있어 유일 인덱스가 거절하면 409다. */
    private fun <T> claim(block: () -> T): T =
        try { requireNotNull(transaction.execute { block() }) } catch (_: DataIntegrityViolationException) { throw ContentFailure(409, OPEN_JOB_EXISTS) }

    /** 저장이 끝난 작업을 AI에 접수시킨다. 접수 응답이 없으면 502를 반환한다. */
    private fun handOff(
        job: PreprocessingJobEntity, numbers: List<Int>, ownerDetail: Boolean = true,
        creditLimit: BigDecimal? = null, creditReservationId: String? = null,
    ): PreprocessingJobResponse {
        try {
            ai.accept(PreprocessingAiRequest(job.id, job.workId, numbers, creditLimit, creditReservationId))
        } catch (e: PreprocessingAiFailure) {
            log.warn("preprocessing job {} was not accepted by the AI service: {}", job.id, e.code)
            // 응답이 없어도 worker가 이미 실행권을 얻었을 수 있다. update만 실행권 없는 queued 상태일 때 실패로 끝낸다.
            if (job.kind == PreprocessingKind.UPDATE)
                runCatching { build.failQueued(UUID.fromString(job.id), UUID.fromString(job.memberId), "AI_INTAKE_FAILED") }
            throw ContentFailure(502, "전처리를 시작하지 못했어요. 잠시 뒤 다시 시도해 주세요.", "PREPROCESSING_AI_FAILED")
        }
        return if(ownerDetail) ownerView(job) else view(job)
    }

    private fun ownedWork(workId: String, owner: String): WorkEntity =
        works.findById(workId).orElse(null)?.takeIf { (it.ownerId == owner || operatorReading()) && it.deletedAt == null } ?: throw ContentFailure(404, "작품을 찾을 수 없어요.")

    /** Content 소유 회차·원고를 고정한다. World 포트에는 결과만 넘긴다. */
    private fun freeze(workId: String, owner: String): ManuscriptBuildInput {
        build.requireEnabled()
        return snapshot.read(workId, owner)
    }

    private fun freezeUpdate(workId: String, excluded: Set<ManuscriptBuildVersion>, only: Set<Int>? = null): ManuscriptBuildInput? {
        build.requireEnabled()
        return snapshot.readPublished(workId) { number, versionId -> (only == null || number in only) && !excluded.blocks(number, versionId) }
    }

    private fun missingSnapshot() = ContentFailure(409, "최초 입력을 확인할 수 없어 작업 상태를 확인해야 해요.", "PREPROCESSING_SNAPSHOT_MISSING")

    private fun guardQueuedSnapshot(job: PreprocessingJobEntity, frozen: List<Int>) {
        if (job.status == PreprocessingStatus.QUEUED && frozen.isEmpty())
            throw missingSnapshot()
    }

    private fun missing() = ContentFailure(404, "전처리 작업을 찾을 수 없어요.")

    private fun view(job: PreprocessingJobEntity) = PreprocessingJobResponse(job.id,job.workId,job.status,job.done,job.total,
        job.failedEpisodes,job.failedReason,job.startedAt?.toString(),job.finishedAt?.toString())

    /** 업데이트 작업 요약이다. 상태·사유는 build 응답과 같은 값(만료된 실행은 unknown)이고 World 작업 행이 없으면 Content 행의 값이다. */
    private fun updateView(job: PreprocessingJobEntity): PreprocessingUpdateResponse {
        val detail = runCatching { UUID.fromString(job.id) to UUID.fromString(job.memberId) }.getOrNull()?.let { (id, owner) -> build.status(id, owner) }
        return PreprocessingUpdateResponse(job.id, detail?.status ?: job.status, frozenNumbers(job.id, job.workId, job.memberId), detail?.failureCode ?: job.failedReason)
    }

    private fun ownerView(job: PreprocessingJobEntity, inspectQueued: Boolean = false): PreprocessingJobResponse {
        val detail = runCatching { UUID.fromString(job.id) to UUID.fromString(job.memberId) }.getOrNull()
            ?.let { (id, owner) -> build.status(id, owner) }
        val recovery = if (inspectQueued && detail == null && job.status == PreprocessingStatus.QUEUED) "manual_review"
        else if (detail == null && job.status == PreprocessingStatus.FAILED) {
            if (requiresLoadReview(job.workId)) "manual_review" else "new_request"
        } else null
        return view(job).copy(build=detail,recovery=recovery)
    }

    /** 작품의 OPEN(initial·update) 행을 한곳에서 pull-refresh한다(#71). */
    private fun refreshOpenJobs(workId: String) {
        PreprocessingStatus.OPEN.forEach { status ->
            jobs.findByWorkIdAndStatus(workId, status).forEach { refreshOpen(it) }
        }
    }

    /**
     * World prep-snapshot을 Content 트랜잭션·잠금 밖에서 읽고, OPEN 행만 관측 시각으로 갱신한다(#71).
     * World를 못 읽으면 저장된 값을 그대로 둔다(판단용 World HTTP는 원래처럼 503).
     */
    private fun refreshOpen(job: PreprocessingJobEntity): PreprocessingJobEntity {
        if (job.status !in PreprocessingStatus.OPEN) return job
        val snap = runCatching { build.prepSnapshot(job.id, job.workId, job.memberId) }.getOrNull() ?: return job
        return applySnapshot(job, snap)
    }

    private fun applySnapshot(job: PreprocessingJobEntity, snap: PrepSnapshot): PreprocessingJobEntity =
        claim {
            val locked = jobs.lock(job.id) ?: return@claim job
            if (locked.status !in PreprocessingStatus.OPEN) return@claim locked
            locked.applyWorldSnapshot(snap.status, snap.done, snap.failedEpisodes, snap.failureCode, Instant.now())
            jobs.saveAndFlush(locked)
        }

    companion object {
        /** AI가 접수하지 않았을 때 작업에 남기는 고정 사유다. 호출 오류의 내용은 담지 않는다. */
        const val AI_CALL_FAILED = "AI 서비스가 전처리 요청을 받지 못했어요."
        private const val OPEN_JOB_EXISTS = "이미 진행 중이거나 완료된 전처리 작업이 있어요."
        /** 작품에 연결된 세계관이 없을 때 업데이트 접수의 결과 코드다. 첫 발행은 이때 최초 구축을 접수한다. */
        private const val NO_WORLD = "NO_WORLD"
        /** 연결된 세계관의 최초 구축이 끝나지 않았을 때 업데이트 접수의 결과 코드다. 발행은 마지막 최초 구축이 실패했거나 없으면 그 세계관에 다시 접수한다. */
        private const val INITIAL_NOT_COMPLETED = "INITIAL_NOT_COMPLETED"
        // ponytail: 원고 전처리 최초 구축 실측 전 상한. 실측 뒤 WORLD_PREPROCESSING_CREDIT_LIMIT을 맞춘다.
        val WORLD_PREPROCESSING_CREDIT_LIMIT: BigDecimal = BigDecimal("100")
        /** World 작업 행에만 있는 상태다(적재 결과 확인 대기). Content·운영 화면에서는 loading이다. */
        private const val UNCONFIRMED = "unknown"
    }
    private fun frozenNumbers(id: String, work: String, owner: String) =
        build.frozenVersions(id, work, owner).map { it.number }

    private fun worldPrep(work: String, world: java.util.UUID) = build.worldPrep(work, world)

    private fun requiresLoadReview(workId: String): Boolean {
        val failed = jobs.findByWorkIdAndStatus(workId, PreprocessingStatus.FAILED).map {
            FailedPrepJob(it.id, it.worldId, it.failedReason, it.done, it.total, it.failedEpisodes.toList())
        }
        val workWorld = works.findById(workId).orElse(null)?.worldStudioId
        return build.requiresLoadReview(workWorld, failed)
    }

}
